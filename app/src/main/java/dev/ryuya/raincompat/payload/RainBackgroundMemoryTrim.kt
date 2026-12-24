package dev.ryuya.raincompat.payload

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.View
import dev.ryuya.raincompat.BuildConfig
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.security.MessageDigest
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Rain のバックグラウンド待機時に GPU キャッシュと未使用 Scudo ヒープを回収する判定ポリシー。 */
internal object RainBackgroundTrimPolicy {
    const val IDLE_DELAY_MS: Long = 8_000L

    /** 表示中 Activity も可視ウィンドウも無い場合のみ回収対象とする。 */
    fun shouldTrim(startedActivities: Int, hasVisibleWindow: Boolean): Boolean =
        startedActivities <= 0 && !hasVisibleWindow
}

/**
 * RainCompatibilityTools APK 内の署名検証済み JNI ライブラリ（libraincompat_heap_purge.so）経由で
 * Bionic Scudo の mallopt(M_PURGE_ALL, 0) を呼び出し、解放済みネイティブヒープの空きプールを
 * OS へ返却するヘルパ。機能・通信・保持状態には一切影響しない。
 */
internal object RainNativeHeapPurge {
    private const val TAG = "RainCompat"
    private const val SIGNER_SHA256 =
        "7fff3c5765ee1fb0a351c286ec190de50905feac997c9a991befe6fd6fb4c281"
    private const val LIB_NAME = "raincompat_heap_purge"

    private val loadAttempted = AtomicBoolean(false)
    @Volatile private var loaded = false

    internal data class ApkCandidate(val sourceDir: String, val fromVisiblePackage: Boolean)

    /** 更新前のパスが埋め込まれていても、現在のインストール先を優先する。 */
    internal fun selectApkCandidate(
        visibleSourceDir: String?,
        bundledPath: String?,
        isRegularFile: (String) -> Boolean = { File(it).isFile },
    ): ApkCandidate? =
        when {
            !visibleSourceDir.isNullOrEmpty() && isRegularFile(visibleSourceDir) ->
                ApkCandidate(visibleSourceDir, fromVisiblePackage = true)
            !bundledPath.isNullOrEmpty() && isRegularFile(bundledPath) ->
                ApkCandidate(bundledPath, fromVisiblePackage = false)
            else -> null
        }

    /** 未使用 Scudo ネイティブヒープの返却を試行し、成功時のみ true を返す。 */
    fun purge(context: Context): Boolean {
        if (!ensureLoaded(context)) return false
        return try {
            nativePurge()
        } catch (error: LinkageError) {
            Log.w(TAG, "NATIVE_HEAP_PURGE_FAILED ${error.javaClass.simpleName}")
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun ensureLoaded(context: Context): Boolean {
        if (loaded) return true
        if (!loadAttempted.compareAndSet(false, true)) return loaded
        try {
            val pm = context.packageManager
            val visibleInfo =
                runCatching {
                    pm.getPackageInfo(
                        BuildConfig.APPLICATION_ID,
                        PackageManager.GET_SIGNING_CERTIFICATES,
                    )
                }.getOrNull()
            // Rain から現在のインストール先を参照できない場合に限り、埋め込みパスを使う。
            val bundledPath =
                runCatching {
                    RainNativeHeapPurge::class
                        .java
                        .classLoader
                        ?.getResourceAsStream("assets/raincompat_apk")
                        ?.bufferedReader()
                        ?.use { it.readText().trim() }
                }.getOrNull()
            val candidate =
                selectApkCandidate(visibleInfo?.applicationInfo?.sourceDir, bundledPath)
                    ?: throw IllegalStateException("RainCompat APK path unavailable")
            val sourceDir = candidate.sourceDir
            val apkFile = File(sourceDir)
            check(
                sourceDir.startsWith("/data/app/") &&
                    apkFile.isFile &&
                    apkFile.name == "base.apk" &&
                    apkFile.canonicalPath == sourceDir,
            ) {
                "Unexpected RainCompat APK path"
            }
            // 埋め込みパスを選んだ場合は、ロードする APK 自体の署名を検証する。
            val pkgInfo =
                if (candidate.fromVisiblePackage) {
                    checkNotNull(visibleInfo)
                } else {
                    checkNotNull(
                        pm.getPackageArchiveInfo(
                            sourceDir,
                            PackageManager.GET_SIGNING_CERTIFICATES,
                        ),
                    )
                }
            val certificate = checkNotNull(pkgInfo.signingInfo?.apkContentsSigners?.singleOrNull())
            val digest =
                MessageDigest.getInstance("SHA-256")
                    .digest(certificate.toByteArray())
                    .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            check(digest == SIGNER_SHA256) { "Unexpected RainCompat APK signer" }

            val fileName = "lib$LIB_NAME.so"
            val libDir =
                if (candidate.fromVisiblePackage) pkgInfo.applicationInfo?.nativeLibraryDir else null
            val extracted = libDir?.let { File(it, fileName) }
            if (extracted != null && extracted.isFile) {
                System.load(extracted.absolutePath)
            } else {
                val abis =
                    if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS
                    else Build.SUPPORTED_32_BIT_ABIS
                val entry =
                    ZipFile(sourceDir).use { zip ->
                        abis
                            .asSequence()
                            .map { "lib/$it/$fileName" }
                            .firstOrNull { zip.getEntry(it)?.method == ZipEntry.STORED }
                    } ?: throw UnsatisfiedLinkError("No compatible stored library $LIB_NAME")
                System.load("$sourceDir!/$entry")
            }
            loaded = true
        } catch (error: Exception) {
            Log.w(TAG, "NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        } catch (error: LinkageError) {
            Log.w(TAG, "NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        }
        return loaded
    }

    @JvmStatic private external fun nativePurge(): Boolean
}

/**
 * Rain の既存 LSPatch 内で動作し、アプリが完全にバックグラウンドへ退避してから一定時間経過したときに
 * 未解放の GPU テクスチャ・グリフキャッシュ・非表示描画コンテキストおよび Scudo 空きプールを安全に解放する。
 * 音声通話・PiP・通知・スクロール状態は維持し、定期ポーリングや常駐サービスは追加しない。
 */
@SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "PrivateApi")
internal object RainBackgroundMemoryTrim {
    private const val TAG = "RainCompat"
    private val installed = AtomicBoolean(false)
    private val recordedOnce = AtomicBoolean(false)

    private val hardwareRendererClass: Class<*>? by lazy {
        runCatching {
            Class.forName(
                RainPayloadDexBindings.className(
                    "rain_bg_memory_trim",
                    "hardwareRenderer",
                    "android.graphics.HardwareRenderer",
                ),
            )
        }.getOrNull()
    }

    private val trimCachesMethod: Method? by lazy {
        runCatching {
            hardwareRendererClass
                ?.getDeclaredMethod("trimCaches", Int::class.javaPrimitiveType)
                ?.apply { isAccessible = true }
        }.getOrNull()
    }

    private val cacheTrimAll: Int? by lazy {
        runCatching {
            hardwareRendererClass
                ?.getDeclaredField("CACHE_TRIM_ALL")
                ?.apply { isAccessible = true }
                ?.getInt(null)
        }.getOrNull()
    }

    private val trimMemoryMethod: Method? by lazy {
        runCatching {
            hardwareRendererClass
                ?.getDeclaredMethod("trimMemory", Int::class.javaPrimitiveType)
                ?.apply { isAccessible = true }
        }.getOrNull()
    }

    private val windowManagerGlobalClass: Class<*>? by lazy {
        runCatching {
            Class.forName(
                RainPayloadDexBindings.className(
                    "rain_bg_memory_trim",
                    "windowManagerGlobal",
                    "android.view.WindowManagerGlobal",
                ),
            )
        }.getOrNull()
    }

    private val wmgGetInstance: Method? by lazy {
        runCatching { windowManagerGlobalClass?.getMethod("getInstance") }.getOrNull()
    }

    private val wmgTrimMemory: Method? by lazy {
        runCatching {
            windowManagerGlobalClass?.getMethod("trimMemory", Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    private val wmgViewsField: Field? by lazy {
        runCatching {
            windowManagerGlobalClass?.getDeclaredField("mViews")?.apply { isAccessible = true }
        }.getOrNull()
    }

    /** Application ライフサイクル監視を 1 回だけ登録し、非表示時の遅延メモリ回収を有効化する。 */
    fun install(app: Application) {
        if (!installed.compareAndSet(false, true)) return
        val main = Handler(Looper.getMainLooper())
        val started = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())

        val trimTask = Runnable {
            if (!RainBackgroundTrimPolicy.shouldTrim(started.size, hasVisibleWindow())) {
                return@Runnable
            }
            try {
                trimGraphicsIfHidden()
                val purged = RainNativeHeapPurge.purge(app)
                Log.i(TAG, "BG_MEMORY_TRIM_EXECUTED heapPurged=$purged")
                if (recordedOnce.compareAndSet(false, true)) {
                    Diagnostics.event("bg_memory_trimmed")
                }
            } catch (error: Exception) {
                Log.w(TAG, "BG_MEMORY_TRIM_FAILED ${error.javaClass.simpleName}")
            } catch (error: LinkageError) {
                Log.w(TAG, "BG_MEMORY_TRIM_FAILED ${error.javaClass.simpleName}")
            }
        }

        fun scheduleIfBackground() {
            if (started.isNotEmpty()) return
            main.removeCallbacks(trimTask)
            main.postDelayed(trimTask, RainBackgroundTrimPolicy.IDLE_DELAY_MS)
        }

        app.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
                    Unit

                override fun onActivityStarted(activity: Activity) {
                    started.add(activity)
                    main.removeCallbacks(trimTask)
                }

                override fun onActivityResumed(activity: Activity) {
                    started.add(activity)
                    main.removeCallbacks(trimTask)
                }

                override fun onActivityPaused(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) {
                    started.remove(activity)
                    scheduleIfBackground()
                }

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) =
                    Unit

                override fun onActivityDestroyed(activity: Activity) {
                    started.remove(activity)
                    scheduleIfBackground()
                }
            },
        )
        Log.i(TAG, "BG_MEMORY_TRIM_READY")
    }

    private fun hasVisibleWindow(): Boolean =
        runCatching {
            val instance = wmgGetInstance?.invoke(null) ?: return false
            val views = wmgViewsField?.get(instance) as? List<*> ?: return false
            views.any { (it as? View)?.windowVisibility == View.VISIBLE }
        }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun trimGraphicsIfHidden() {
        val all = cacheTrimAll
        if (all != null) {
            runCatching { trimCachesMethod?.invoke(null, all) }
        }
        val wmg = runCatching { wmgGetInstance?.invoke(null) }.getOrNull()
        if (wmg != null && wmgTrimMemory != null) {
            wmgTrimMemory?.invoke(wmg, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        } else {
            trimMemoryMethod?.invoke(null, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        }
    }
}

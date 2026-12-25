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
import android.view.inspector.WindowInspector
import dev.ryuya.raincompat.BuildConfig
import java.io.File
import java.lang.reflect.Method
import java.security.MessageDigest
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal enum class TrimResult { SUCCESS, UNSUPPORTED, FAILED }

/** Rain のバックグラウンド待機時に GPU キャッシュと未使用 Scudo ヒープを回収する判定ポリシー。 */
internal object RainBackgroundTrimPolicy {
    const val IDLE_DELAY_MS: Long = 8_000L

    /** 表示中 Activity も可視ウィンドウも無い場合のみ回収対象とする。 */
    fun shouldTrim(startedActivities: Int, hasVisibleWindow: () -> Boolean): Boolean =
        startedActivities == 0 && runCatching { !hasVisibleWindow() }.getOrDefault(false)

    fun event(graphics: TrimResult, heap: TrimResult): String = when {
        graphics == TrimResult.SUCCESS && heap == TrimResult.SUCCESS -> "bg_memory_trimmed"
        graphics == TrimResult.SUCCESS || heap == TrimResult.SUCCESS -> "bg_memory_trim_partial"
        graphics == TrimResult.FAILED || heap == TrimResult.FAILED -> "bg_memory_trim_failed"
        else -> "bg_memory_trim_unsupported"
    }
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

    // 準備と回収はいずれも同じ直列ワーカーで行う。
    private var loadResult: TrimResult? = null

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

    fun purge(): TrimResult = try {
        if (nativePurge()) TrimResult.SUCCESS else TrimResult.FAILED
    } catch (error: LinkageError) {
        Log.w(TAG, "NATIVE_HEAP_PURGE_FAILED ${error.javaClass.simpleName}")
        TrimResult.FAILED
    }

    fun prepare(context: Context): TrimResult =
        loadResult ?: load(context).also { loadResult = it }

    @Suppress("DEPRECATION")
    private fun load(context: Context): TrimResult {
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
                    } ?: return TrimResult.UNSUPPORTED
                System.load("$sourceDir!/$entry")
            }
            return TrimResult.SUCCESS
        } catch (error: Exception) {
            Log.w(TAG, "NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        } catch (error: LinkageError) {
            Log.w(TAG, "NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        }
        return TrimResult.FAILED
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
    private var lastEvent: String? = null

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

    /** 可視性の判定と描画処理だけをメインスレッドで行い、復帰時は古い予約を無効にする。 */
    fun install(app: Application) {
        if (!installed.compareAndSet(false, true)) return
        val main = Handler(Looper.getMainLooper())
        val started = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
        val generation = AtomicLong()
        var pending: Future<*>? = null

        fun canTrim() = RainBackgroundTrimPolicy.shouldTrim(started.size) {
            WindowInspector.getGlobalWindowViews().any { it.windowVisibility == View.VISIBLE }
        }

        val trimTask = Runnable {
            if (!canTrim()) return@Runnable
            val ticket = generation.get()
            pending = payloadWorker.submit {
                if (generation.get() != ticket) return@submit
                val load = RainNativeHeapPurge.prepare(app)
                main.post {
                    // 署名検証やロード中に復帰した場合や、新たにウィンドウが表示された場合も中止する。
                    if (generation.get() != ticket || !canTrim()) return@post
                    val graphics = runCatching { trimGraphics() }.getOrDefault(TrimResult.FAILED)
                    pending = payloadWorker.submit purge@{
                        if (generation.get() != ticket) return@purge
                        val heap = if (load == TrimResult.SUCCESS) RainNativeHeapPurge.purge() else load
                        val event = RainBackgroundTrimPolicy.event(graphics, heap)
                        Log.i(TAG, "BG_MEMORY_TRIM graphics=$graphics heap=$heap")
                        if (lastEvent != event) {
                            lastEvent = event
                            Diagnostics.event(event)
                        }
                    }
                }
            }
        }

        fun cancelTrim() {
            generation.incrementAndGet()
            main.removeCallbacks(trimTask)
            pending?.cancel(false)
            pending = null
        }

        fun scheduleIfBackground() {
            if (started.isNotEmpty()) return
            cancelTrim()
            main.postDelayed(trimTask, RainBackgroundTrimPolicy.IDLE_DELAY_MS)
        }

        app.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                    cancelTrim()
                }

                override fun onActivityStarted(activity: Activity) {
                    started.add(activity)
                    cancelTrim()
                }

                override fun onActivityResumed(activity: Activity) {
                    started.add(activity)
                    cancelTrim()
                }

                override fun onActivityPaused(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) {
                    started.remove(activity)
                    scheduleIfBackground()
                }

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

                override fun onActivityDestroyed(activity: Activity) {
                    started.remove(activity)
                    scheduleIfBackground()
                }
            },
        )
        Log.i(TAG, "BG_MEMORY_TRIM_READY")
    }

    @Suppress("DEPRECATION")
    private fun trimGraphics(): TrimResult {
        var result = TrimResult.UNSUPPORTED
        fun invoke(method: Method?, receiver: Any?, level: Int): Boolean {
            if (method == null) return false
            val success = runCatching { method.invoke(receiver, level) != false }.getOrDefault(false)
            if (success) result = TrimResult.SUCCESS
            else if (result != TrimResult.SUCCESS) result = TrimResult.FAILED
            return success
        }
        cacheTrimAll?.let { invoke(trimCachesMethod, null, it) }
        val level = ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        val manager = runCatching { wmgGetInstance?.invoke(null) }.onFailure {
            if (result != TrimResult.SUCCESS) result = TrimResult.FAILED
        }.getOrNull()
        if (manager == null || !invoke(wmgTrimMemory, manager, level)) {
            invoke(trimMemoryMethod, null, level)
        }
        return result
    }
}

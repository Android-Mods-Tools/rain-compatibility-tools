package dev.ryuya.raincompat

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import java.io.File
import java.io.StringWriter
import java.util.Properties
import org.luckypray.dexkit.DexKitBridge

/**
 * RainCompatibilityTools の機能別 DexKit リゾルバー群。
 * マネージャー側アプリプロセスで framework.jar を解析し、SharedPreferences へ同期永続化する。
 * LSPatch 適用時には解決済みバインディングをペイロード APK 内アセットとして埋め込む。
 */
internal object RainDexResolvers {
    private const val TAG = "RainCompat"
    const val FRAMEWORK_JAR = "/system/framework/framework.jar"
    const val FEATURE_RESOURCE_RETRY = "rain_resource_retry"
    const val FEATURE_BG_MEMORY_TRIM = "rain_bg_memory_trim"
    const val SCHEMA_VERSION = 2
    private const val PREFS_NAME = "dexkit_feature_cache"
    private const val STATE_READY = "ready"
    private const val STATE_MISSING = "missing"

    val ALL_FEATURES = setOf(FEATURE_RESOURCE_RETRY, FEATURE_BG_MEMORY_TRIM)

    @Volatile private var nativeLoaded = false

    @Synchronized
    private fun ensureNativeLoaded() {
        if (nativeLoaded) return
        System.loadLibrary("dexkit")
        nativeLoaded = true
    }

    /** キャッシュ世代キーを schemaVersion および Build.FINGERPRINT を含めて生成する。 */
    internal fun buildCacheKey(
        feature: String,
        schemaVersion: Int,
        moduleVersion: Int,
        fingerprint: String,
        jarLength: Long,
        jarMtime: Long,
        jarPath: String,
    ): String =
        listOf(
            feature,
            schemaVersion.toString(),
            moduleVersion.toString(),
            fingerprint,
            jarLength.toString(),
            jarMtime.toString(),
            jarPath,
        ).joinToString("|")

    private fun buildKey(feature: String, jar: File): String =
        buildCacheKey(
            feature = feature,
            schemaVersion = SCHEMA_VERSION,
            moduleVersion = BuildConfig.VERSION_CODE,
            fingerprint = Build.FINGERPRINT.orEmpty(),
            jarLength = jar.length(),
            jarMtime = jar.lastModified(),
            jarPath = jar.path,
        )

    /**
     * キャッシュ参照・探索・保存を一貫したポリシーで実行する。
     * 一時例外（I/O や JNI 失敗）はキャッシュへ保存せず、正常探索での未一致のみ STATE_MISSING を保存する。
     */
    internal fun resolveWithCache(
        key: String,
        readRaw: (String) -> String?,
        writeRaw: (String, String) -> Unit,
        scan: () -> Map<String, String>?,
        onFailure: (Throwable) -> Unit = {},
    ): Map<String, String>? {
        readRaw(key)?.let { raw ->
            decode(raw)?.let { (ready, map) -> return map.takeIf { ready } }
        }
        val scanned =
            try {
                scan()
            } catch (error: Exception) {
                onFailure(error)
                return null
            } catch (error: LinkageError) {
                onFailure(error)
                return null
            }
        val bindings = scanned.orEmpty()
        val ready = bindings.isNotEmpty()
        writeRaw(key, encode(ready, bindings))
        return bindings.takeIf { ready }
    }

    /** 指定機能の DexKit 解決結果をキャッシュまたは新規解析から取得する。 */
    @Synchronized
    fun resolveFeature(context: Context, feature: String): Map<String, String>? {
        val jar = File(FRAMEWORK_JAR).takeIf { it.isFile && it.canRead() } ?: return null
        val key = buildKey(feature, jar)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return resolveWithCache(
            key = key,
            readRaw = { prefs.getString(it, null) },
            writeRaw = { cacheKey, encoded ->
                saveEncodedEntry(prefs, cacheKey, encoded)
            },
            scan = {
                ensureNativeLoaded()
                DexKitBridge.create(jar.path).use { bridge ->
                    bridge.setThreadNum(2)
                    scanFeature(feature, bridge)
                }
            },
            onFailure = { error ->
                Log.w(TAG, "DEXKIT_FAILED feature=$feature ${error.javaClass.simpleName}: ${error.message}")
            },
        )?.also { resolved ->
            Log.i(TAG, "DEXKIT_RESOLVED feature=$feature bindings=${resolved.size}")
        }
    }

    /** ペイロード埋め込み用に全機能の DexKit 解決結果を生成し Properties 文字列で返す。 */
    @Synchronized
    fun buildPayloadProperties(context: Context): String {
        val jar = File(FRAMEWORK_JAR).takeIf { it.isFile && it.canRead() } ?: return ""
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val missing = ALL_FEATURES.filter { feature ->
            prefs.getString(buildKey(feature, jar), null) == null
        }
        if (missing.isNotEmpty()) {
            try {
                ensureNativeLoaded()
                DexKitBridge.create(jar.path).use { bridge ->
                    bridge.setThreadNum(2)
                    for (feature in missing) {
                        val key = buildKey(feature, jar)
                        val resolved =
                            resolveWithCache(
                                key = key,
                                readRaw = { prefs.getString(it, null) },
                                writeRaw = { cacheKey, encoded ->
                                    saveEncodedEntry(prefs, cacheKey, encoded)
                                },
                                scan = { scanFeature(feature, bridge) },
                                onFailure = { error ->
                                    Log.w(
                                        TAG,
                                        "DEXKIT_FAILED feature=$feature ${error.javaClass.simpleName}: ${error.message}",
                                    )
                                },
                            )
                        Log.i(TAG, "DEXKIT_RESOLVED feature=$feature bindings=${resolved?.size ?: 0}")
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "DEXKIT_PAYLOAD_BUILD_FAILED ${error.javaClass.simpleName}: ${error.message}")
            } catch (error: LinkageError) {
                Log.w(TAG, "DEXKIT_PAYLOAD_BUILD_FAILED ${error.javaClass.simpleName}: ${error.message}")
            }
        }
        val props = Properties()
        props.setProperty("schema.version", SCHEMA_VERSION.toString())
        props.setProperty("build.fingerprint", Build.FINGERPRINT.orEmpty())
        props.setProperty("framework.length", jar.length().toString())
        props.setProperty("framework.mtime", jar.lastModified().toString())
        props.setProperty("module.version", BuildConfig.VERSION_CODE.toString())
        for (feature in ALL_FEATURES) {
            val raw = prefs.getString(buildKey(feature, jar), null) ?: continue
            val (ready, bindings) = decode(raw) ?: continue
            if (!ready) continue
            for ((k, v) in bindings) {
                props.setProperty("$feature.$k", v)
            }
        }
        val writer = StringWriter()
        props.store(writer, "RainCompat DexKit Bindings")
        return writer.toString()
    }

    private fun scanFeature(feature: String, bridge: DexKitBridge): Map<String, String>? =
        when (feature) {
            FEATURE_RESOURCE_RETRY -> scanResourceRetry(bridge)
            FEATURE_BG_MEMORY_TRIM -> scanBgMemoryTrim(bridge)
            else -> null
        }

    private fun scanResourceRetry(bridge: DexKitBridge): Map<String, String>? {
        val createActivity = bridge.findMethod {
            searchPackages("android.app")
            matcher {
                name = "createActivityContext"
                paramCount = 6
            }
        }.singleOrNull() ?: return null

        val createResources = bridge.findMethod {
            searchPackages("android.app")
            matcher {
                name = "createBaseTokenResources"
                paramCount = 11
                returnType = "android.content.res.Resources"
            }
        }.singleOrNull() ?: return null

        val activityThread = createActivity.paramTypeNames.getOrNull(0) ?: return null
        val loadedApk = createActivity.paramTypeNames.getOrNull(1) ?: return null
        val compatInfo = createResources.paramTypeNames.getOrNull(8) ?: return null

        return mapOf(
            "contextImpl" to createActivity.declaredClassName,
            "activityThread" to activityThread,
            "loadedApk" to loadedApk,
            "resourcesManager" to createResources.declaredClassName,
            "compatInfo" to compatInfo,
        )
    }

    private fun scanBgMemoryTrim(bridge: DexKitBridge): Map<String, String>? {
        val hardwareRenderer = bridge.findClass {
            searchPackages("android.graphics")
            matcher {
                fields { add { name = "CACHE_TRIM_ALL"; type = "int" } }
                methods {
                    add { name = "trimCaches"; paramTypes("int") }
                    add { name = "trimMemory"; paramTypes("int") }
                }
            }
        }.singleOrNull()?.name ?: return null

        val windowManagerGlobal = bridge.findClass {
            searchPackages("android.view")
            matcher {
                fields { add { name = "mViews" } }
                methods {
                    add { name = "getInstance"; paramCount = 0 }
                    add { name = "trimMemory"; paramTypes("int") }
                }
            }
        }.singleOrNull()?.name ?: return null

        return mapOf(
            "hardwareRenderer" to hardwareRenderer,
            "windowManagerGlobal" to windowManagerGlobal,
        )
    }

    @SuppressLint("ApplySharedPref") // ペイロード生成直後の整合性保証のため同期 commit() を使用する。
    private fun saveEncodedEntry(
        prefs: SharedPreferences,
        key: String,
        encoded: String,
    ) {
        val edit = prefs.edit()
        val prefix = key.substringBefore('|') + "|"
        for (existing in prefs.all.keys) {
            if (existing != key && existing.startsWith(prefix)) edit.remove(existing)
        }
        edit.putString(key, encoded).commit()
    }

    internal fun encode(ready: Boolean, bindings: Map<String, String>): String = buildString {
        append(if (ready) STATE_READY else STATE_MISSING)
        for ((k, v) in bindings) append('\n').append(k).append('=').append(v)
    }

    internal fun decode(raw: String): Pair<Boolean, Map<String, String>>? {
        val lines = raw.split('\n')
        val state = lines.firstOrNull()?.takeIf { it == STATE_READY || it == STATE_MISSING } ?: return null
        val map = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val sep = line.indexOf('=')
            if (sep <= 0) continue
            map[line.substring(0, sep)] = line.substring(sep + 1)
        }
        return (state == STATE_READY) to map
    }
}

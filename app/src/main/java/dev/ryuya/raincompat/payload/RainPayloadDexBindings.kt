package dev.ryuya.raincompat.payload

import android.os.Build
import java.io.File
import java.util.Properties

/**
 * CacheInstaller がペイロード APK へ埋め込んだ機能別 DexKit 解決結果を
 * schemaVersion・Build.FINGERPRINT・framework.jar 世代一致検証付きで読み出す軽量ローダー。
 */
internal object RainPayloadDexBindings {
    private const val FRAMEWORK_JAR = "/system/framework/framework.jar"
    private const val ASSET_NAME = "assets/raincompat_dexkit.properties"
    const val EXPECTED_SCHEMA_VERSION = 2

    private val properties: Properties? by lazy {
        runCatching {
            val jar = File(FRAMEWORK_JAR).takeIf { it.isFile } ?: return@runCatching null
            val stream =
                RainPayloadDexBindings::class.java.classLoader?.getResourceAsStream(ASSET_NAME)
                    ?: return@runCatching null
            val loaded = Properties().apply { stream.use { load(it) } }
            val valid =
                isMatchingGeneration(
                    loaded = loaded,
                    expectedSchemaVersion = EXPECTED_SCHEMA_VERSION,
                    currentFingerprint = Build.FINGERPRINT.orEmpty(),
                    jarLength = jar.length(),
                    jarMtime = jar.lastModified(),
                )
            loaded.takeIf { valid }
        }.getOrNull()
    }

    /** 埋め込み Properties が現在の OS・framework.jar・スキーマ世代と完全一致するか検証する。 */
    internal fun isMatchingGeneration(
        loaded: Properties,
        expectedSchemaVersion: Int,
        currentFingerprint: String,
        jarLength: Long,
        jarMtime: Long,
    ): Boolean {
        val schemaVersion = loaded.getProperty("schema.version")?.toIntOrNull()
        val expectedFingerprint = loaded.getProperty("build.fingerprint").orEmpty()
        val expectedLength = loaded.getProperty("framework.length")?.toLongOrNull()
        val expectedMtime = loaded.getProperty("framework.mtime")?.toLongOrNull()
        if (schemaVersion != expectedSchemaVersion) return false
        if (currentFingerprint.isNotEmpty() && expectedFingerprint != currentFingerprint) return false
        if (expectedLength != jarLength || expectedMtime != jarMtime) return false
        return true
    }

    /** 機能名とキーに対応する DexKit 解決済みクラス名を返す（不一致時は既定値へフォールバック）。 */
    fun className(feature: String, key: String, fallback: String): String =
        properties?.getProperty("$feature.$key")?.takeIf { it.isNotBlank() } ?: fallback
}

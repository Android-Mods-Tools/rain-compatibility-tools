package dev.ryuya.raincompat.payload

import java.io.File
import java.util.Properties

/**
 * CacheInstaller がペイロード APK へ埋め込んだ機能別 DexKit 解決結果を
 * framework.jar の世代一致検証付きで読み出す軽量ローダー。
 */
internal object RainPayloadDexBindings {
    private const val FRAMEWORK_JAR = "/system/framework/framework.jar"
    private const val ASSET_NAME = "assets/raincompat_dexkit.properties"

    private val properties: Properties? by lazy {
        runCatching {
            val jar = File(FRAMEWORK_JAR).takeIf { it.isFile } ?: return@runCatching null
            val stream =
                RainPayloadDexBindings::class.java.classLoader?.getResourceAsStream(ASSET_NAME)
                    ?: return@runCatching null
            val loaded = Properties().apply { stream.use { load(it) } }
            val expectedLength = loaded.getProperty("framework.length")?.toLongOrNull()
            val expectedMtime = loaded.getProperty("framework.mtime")?.toLongOrNull()
            if (expectedLength != jar.length() || expectedMtime != jar.lastModified()) {
                return@runCatching null
            }
            loaded
        }.getOrNull()
    }

    /** 機能名とキーに対応する DexKit 解決済みクラス名を返す（不一致時は既定値へフォールバック）。 */
    fun className(feature: String, key: String, fallback: String): String =
        properties?.getProperty("$feature.$key")?.takeIf { it.isNotBlank() } ?: fallback
}

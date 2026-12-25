package dev.ryuya.raincompat

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** CacheInstaller の動的キャッシュパス解決・DEX 追加・xposed_init 統合を検証する単体テスト。 */
class CacheInstallerPolicyTest {
    @Test
    fun buildsDynamicCachePathFromCrc() {
        assertEquals(
            "/data/user/0/dev.raincord.app/cache/lspatch/dev.raincord.xposed/3404327306.apk",
            CacheInstaller.buildCachePath(3404327306L),
        )
        assertEquals(
            "/data/user/0/dev.raincord.app/cache/lspatch/dev.raincord.xposed/123456789.apk",
            CacheInstaller.buildCachePath(123456789L),
        )
    }

    @Test
    fun findsNextAvailableClassesDexName() {
        assertEquals("classes2.dex", CacheInstaller.nextClassesDexName(setOf("classes.dex")))
        assertEquals(
            "classes3.dex",
            CacheInstaller.nextClassesDexName(setOf("classes.dex", "classes2.dex")),
        )
    }

    @Test
    fun mergesXposedInitEntriesWithoutDuplication() {
        assertEquals(
            "io.github.revenge.xposed.Main\ndev.ryuya.raincompat.payload.RainResourceHook\n",
            CacheInstaller.mergeXposedInitEntries("io.github.revenge.xposed.Main\n"),
        )
        assertEquals(
            "io.github.revenge.xposed.Main\ndev.ryuya.raincompat.payload.RainResourceHook\n",
            CacheInstaller.mergeXposedInitEntries(
                "io.github.revenge.xposed.Main\ndev.ryuya.raincompat.payload.RainResourceHook\n",
            ),
        )
    }

    @Test
    fun gzipPayloadRoundTripsAndCorruptArchivesAreRejected() {
        val dex = ByteArray(150_000) { it.toByte() }
        val compressed = ByteArrayOutputStream()
        GZIPOutputStream(compressed).use { it.write(dex) }
        val output = ByteArrayOutputStream()
        CacheInstaller.copyPayload(output) { name ->
            assertEquals("classes.dex.gzbin", name)
            compressed.toByteArray().inputStream()
        }
        assertArrayEquals(dex, output.toByteArray())
        val truncated = compressed.toByteArray().copyOf(compressed.size() - 3)
        assertThrows(IOException::class.java) {
            CacheInstaller.copyPayload(ByteArrayOutputStream()) { truncated.inputStream() }
        }
    }

    @Test
    fun onlyMainUserOnSupportedSdkCanOperateOnRain() {
        assertEquals(true, CacheInstaller.isSupportedProfile(36, 10_250))
        assertEquals(false, CacheInstaller.isSupportedProfile(35, 10_250))
        assertEquals(false, CacheInstaller.isSupportedProfile(37, 110_250))
        assertEquals(false, CacheInstaller.isSupportedProfile(37, 1_010_250))
    }
}

package dev.ryuya.raincompat

import org.junit.Assert.assertEquals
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
}

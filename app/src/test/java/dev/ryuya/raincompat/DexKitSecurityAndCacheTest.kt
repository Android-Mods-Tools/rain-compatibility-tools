package dev.ryuya.raincompat

import dev.ryuya.raincompat.payload.RainPayloadDexBindings
import java.util.Properties
import org.junit.Assert.*
import org.junit.Test

/** DexKitProvider の認証検証・キャッシュキー拡充・未一致/例外キャッシュ一貫性を検証する単体テスト。 */
class DexKitSecurityAndCacheTest {
    @Test
    fun dexKitProviderAllowsOnlyOwnUid() {
        assertTrue(DexKitProvider.isAuthorizedCaller(callingUid = 10250, ownUid = 10250))
        assertFalse(DexKitProvider.isAuthorizedCaller(callingUid = 10251, ownUid = 10250))
        assertFalse(DexKitProvider.isAuthorizedCaller(callingUid = 0, ownUid = 10250))
        assertFalse(DexKitProvider.isAuthorizedCaller(callingUid = 2000, ownUid = 10250))
    }

    @Test
    fun cacheKeyContainsSchemaVersionAndFingerprint() {
        val key =
            RainDexResolvers.buildCacheKey(
                feature = RainDexResolvers.FEATURE_RESOURCE_RETRY,
                schemaVersion = RainDexResolvers.SCHEMA_VERSION,
                moduleVersion = 13,
                fingerprint = "samsung/dm3q/dm3q:16/BP2A/1:user/release-keys",
                jarLength = 123456L,
                jarMtime = 1700000000L,
                jarPath = RainDexResolvers.FRAMEWORK_JAR,
            )
        assertEquals(
            "rain_resource_retry|2|13|samsung/dm3q/dm3q:16/BP2A/1:user/release-keys|123456|1700000000|/system/framework/framework.jar",
            key,
        )
    }

    @Test
    fun resolveWithCacheDistinguishesNormalMissFromTransientException() {
        val backing = linkedMapOf<String, String>()
        var scanCalls = 0

        // 一時例外時はキャッシュへ保存せず、次回呼び出しで再試行できる。
        val failed =
            RainDexResolvers.resolveWithCache(
                key = "feat|key1",
                readRaw = { backing[it] },
                writeRaw = { k, v -> backing[k] = v },
                scan = {
                    scanCalls++
                    throw UnsatisfiedLinkError("temporary native error")
                },
            )
        assertNull(failed)
        assertTrue(backing.isEmpty())

        // 正常探索でヒットした場合は STATE_READY が保存され、2回目は探索がスキップされる。
        val hit =
            RainDexResolvers.resolveWithCache(
                key = "feat|key1",
                readRaw = { backing[it] },
                writeRaw = { k, v -> backing[k] = v },
                scan = {
                    scanCalls++
                    mapOf("contextImpl" to "android.app.ContextImpl")
                },
            )
        assertEquals(mapOf("contextImpl" to "android.app.ContextImpl"), hit)
        assertEquals(2, scanCalls)

        val cachedHit =
            RainDexResolvers.resolveWithCache(
                key = "feat|key1",
                readRaw = { backing[it] },
                writeRaw = { k, v -> backing[k] = v },
                scan = { error("キャッシュヒット時は再探索してはならない") },
            )
        assertEquals(hit, cachedHit)

        // 正常探索で未一致（null）の場合は STATE_MISSING が保存され、2回目は探索せず null を返す。
        var missScans = 0
        val miss =
            RainDexResolvers.resolveWithCache(
                key = "feat|key2",
                readRaw = { backing[it] },
                writeRaw = { k, v -> backing[k] = v },
                scan = {
                    missScans++
                    null
                },
            )
        assertNull(miss)
        assertEquals(1, missScans)
        assertEquals("missing", backing["feat|key2"])

        val cachedMiss =
            RainDexResolvers.resolveWithCache(
                key = "feat|key2",
                readRaw = { backing[it] },
                writeRaw = { k, v -> backing[k] = v },
                scan = { error("未一致キャッシュヒット時は再探索してはならない") },
            )
        assertNull(cachedMiss)
    }

    @Test
    fun payloadBindingsValidationChecksSchemaFingerprintAndFrameworkMetadata() {
        fun sampleProps(): Properties =
            Properties().apply {
                setProperty("schema.version", RainPayloadDexBindings.EXPECTED_SCHEMA_VERSION.toString())
                setProperty("build.fingerprint", "fp-1")
                setProperty("framework.length", "9999")
                setProperty("framework.mtime", "8888")
            }

        assertTrue(
            RainPayloadDexBindings.isMatchingGeneration(
                loaded = sampleProps(),
                expectedSchemaVersion = RainPayloadDexBindings.EXPECTED_SCHEMA_VERSION,
                currentFingerprint = "fp-1",
                jarLength = 9999L,
                jarMtime = 8888L,
            ),
        )
        // schema.version 不一致で無効化される。
        assertFalse(
            RainPayloadDexBindings.isMatchingGeneration(
                loaded = sampleProps().apply { setProperty("schema.version", "1") },
                expectedSchemaVersion = RainPayloadDexBindings.EXPECTED_SCHEMA_VERSION,
                currentFingerprint = "fp-1",
                jarLength = 9999L,
                jarMtime = 8888L,
            ),
        )
        // Build.FINGERPRINT 不一致（OS OTA）で無効化される。
        assertFalse(
            RainPayloadDexBindings.isMatchingGeneration(
                loaded = sampleProps(),
                expectedSchemaVersion = RainPayloadDexBindings.EXPECTED_SCHEMA_VERSION,
                currentFingerprint = "fp-2",
                jarLength = 9999L,
                jarMtime = 8888L,
            ),
        )
        // framework.jar のサイズ不一致で無効化される。
        assertFalse(
            RainPayloadDexBindings.isMatchingGeneration(
                loaded = sampleProps(),
                expectedSchemaVersion = RainPayloadDexBindings.EXPECTED_SCHEMA_VERSION,
                currentFingerprint = "fp-1",
                jarLength = 10000L,
                jarMtime = 8888L,
            ),
        )
    }
}

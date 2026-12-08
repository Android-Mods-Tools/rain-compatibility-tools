package dev.ryuya.raincompat

import android.app.ApplicationExitInfo
import dev.ryuya.raincompat.payload.RainCrashGuardStore
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

/** RainCrashGuardStore の連続クラッシュ検知・二重計上防止・自動/手動リセットを検証する単体テスト。 */
class RainCrashGuardTest {
    private fun withGuardFile(test: (File) -> Unit) {
        val dir = Files.createTempDirectory("rain-crash-guard-test").toFile()
        try {
            test(File(File(dir, RainCrashGuardStore.GUARD_SUBDIR), RainCrashGuardStore.GUARD_FILE_NAME))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun blocksAfterThreeConsecutiveUnhealthyStartupsAndAvoidsDoubleCounting() = withGuardFile { file ->
        val store = RainCrashGuardStore(file)
        // 1回目起動 -> healthy() 未到達のまま異常終了
        val run1 = store.beginAttempt(now = 1_000L, pid = 101, moduleVersion = 13, fingerprint = "fp1")
        assertTrue(run1.allowed)

        // 2回目起動 -> 1回目の未到達中断をカウント (count=1)
        val run2 = store.beginAttempt(now = 6_000L, pid = 102, moduleVersion = 13, fingerprint = "fp1")
        assertTrue(run2.allowed)
        assertEquals(1, store.readState().crashCount)
        // attach 時に同じ PID=101 の ApplicationExitInfo が来ても二重計上しない（かつ初回 hostVersion 設定で消えない）。
        val attach2 =
            store.reconcileAttached(
                now = 6_100L,
                pid = 102,
                moduleVersion = 13,
                hostVersion = 500L,
                fingerprint = "fp1",
                resetEpoch = 0L,
                previousPid = run2.previousPid,
                previousAttemptTime = run2.previousAttemptTime,
                exitReason = ApplicationExitInfo.REASON_CRASH,
                exitTimestamp = 4_000L,
            )
        assertTrue(attach2.allowed)
        assertEquals(1, store.readState().crashCount)
        assertEquals(500L, store.readState().hostVersion)

        // 3回目起動 -> 2回目の未到達中断をカウント (count=2)
        val run3 = store.beginAttempt(now = 12_000L, pid = 103, moduleVersion = 13, fingerprint = "fp1")
        assertTrue(run3.allowed)
        assertEquals(2, store.readState().crashCount)

        // 4回目起動 -> 3回目の未到達中断でブロック発動 (count=3, blocked=true)
        val run4 = store.beginAttempt(now = 18_000L, pid = 104, moduleVersion = 13, fingerprint = "fp1")
        assertFalse(run4.allowed)
        assertTrue(run4.blocked)
        assertEquals(3, store.readState().crashCount)

        // 別インスタンスで再読み込みしてもブロック状態が維持される。
        val reopened = RainCrashGuardStore(file)
        val run5 = reopened.beginAttempt(now = 25_000L, pid = 105, moduleVersion = 13, fingerprint = "fp1")
        assertFalse(run5.allowed)
        assertTrue(run5.blocked)
    }

    @Test
    fun countsPostHealthyCrashesViaApplicationExitInfoAndIgnoresNormalExits() = withGuardFile { file ->
        val store = RainCrashGuardStore(file)

        // 1回目: healthy() 到達後に通常終了（REASON_USER_REQUESTED）-> カウントされない。
        val run1 = store.beginAttempt(now = 1_000L, pid = 201, moduleVersion = 13, fingerprint = "fp1")
        assertTrue(run1.allowed)
        store.markHealthy(201)

        val run2 = store.beginAttempt(now = 10_000L, pid = 202, moduleVersion = 13, fingerprint = "fp1")
        assertTrue(run2.allowed)
        val attach2 =
            store.reconcileAttached(
                now = 10_100L,
                pid = 202,
                moduleVersion = 13,
                hostVersion = 500L,
                fingerprint = "fp1",
                resetEpoch = 0L,
                previousPid = run2.previousPid,
                previousAttemptTime = run2.previousAttemptTime,
                exitReason = ApplicationExitInfo.REASON_USER_REQUESTED,
                exitTimestamp = 5_000L,
            )
        assertTrue(attach2.allowed)
        assertEquals(0, store.readState().crashCount)

        // 2回目〜4回目: healthy() 到達後 20 秒以内にネイティブ/Java クラッシュを3連続発生させる。
        var pid = 202
        var time = 10_000L
        for (expectedCount in 1..3) {
            store.markHealthy(pid)
            val crashedPid = pid
            val crashAt = time + 5_000L
            pid += 1
            time += 10_000L
            val next = store.beginAttempt(now = time, pid = pid, moduleVersion = 13, fingerprint = "fp1")
            assertTrue(next.allowed)
            val attached =
                store.reconcileAttached(
                    now = time + 100L,
                    pid = pid,
                    moduleVersion = 13,
                    hostVersion = 500L,
                    fingerprint = "fp1",
                    resetEpoch = 0L,
                    previousPid = crashedPid,
                    previousAttemptTime = next.previousAttemptTime,
                    exitReason =
                        if (expectedCount == 2) ApplicationExitInfo.REASON_CRASH_NATIVE
                        else ApplicationExitInfo.REASON_CRASH,
                    exitTimestamp = crashAt,
                )
            assertEquals(expectedCount, store.readState().crashCount)
            assertEquals(expectedCount >= 3, attached.blocked)
            assertEquals(expectedCount < 3, attached.allowed)
        }
    }

    @Test
    fun resetsAutomaticallyOnModuleHostFingerprintOrManualResetEpoch() = withGuardFile { file ->
        fun triggerBlock(store: RainCrashGuardStore) {
            store.beginAttempt(now = 1_000L, pid = 301, moduleVersion = 13, fingerprint = "fp1", hostVersion = 500L)
            store.beginAttempt(now = 2_000L, pid = 302, moduleVersion = 13, fingerprint = "fp1", hostVersion = 500L)
            store.beginAttempt(now = 3_000L, pid = 303, moduleVersion = 13, fingerprint = "fp1", hostVersion = 500L)
            val blocked =
                store.beginAttempt(now = 4_000L, pid = 304, moduleVersion = 13, fingerprint = "fp1", hostVersion = 500L)
            assertTrue(blocked.blocked)
        }

        // 1. モジュール更新で自動解除
        val store = RainCrashGuardStore(file)
        triggerBlock(store)
        val afterModuleUpdate =
            store.beginAttempt(now = 5_000L, pid = 305, moduleVersion = 14, fingerprint = "fp1", hostVersion = 500L)
        assertTrue(afterModuleUpdate.allowed)
        assertTrue(afterModuleUpdate.resetTriggered)

        // 2. OS OTA (Build.FINGERPRINT) 変化で自動解除
        file.delete()
        triggerBlock(store)
        val afterOta =
            store.beginAttempt(now = 5_000L, pid = 306, moduleVersion = 13, fingerprint = "fp2", hostVersion = 500L)
        assertTrue(afterOta.allowed)
        assertTrue(afterOta.resetTriggered)

        // 3. Rain バージョン変化で attach 時に自動解除
        file.delete()
        triggerBlock(store)
        val afterRainUpdate =
            store.reconcileAttached(
                now = 5_000L,
                pid = 307,
                moduleVersion = 13,
                hostVersion = 501L,
                fingerprint = "fp1",
                resetEpoch = 0L,
                previousPid = 304,
                previousAttemptTime = 4_000L,
                exitReason = null,
                exitTimestamp = null,
            )
        assertTrue(afterRainUpdate.allowed)
        assertTrue(afterRainUpdate.resetTriggered)

        // 4. ConfigProvider 経由の手動リセット (resetEpoch) で解除
        file.delete()
        triggerBlock(store)
        val afterManualReset =
            store.reconcileAttached(
                now = 5_000L,
                pid = 308,
                moduleVersion = 13,
                hostVersion = 500L,
                fingerprint = "fp1",
                resetEpoch = 1700000123L,
                previousPid = 304,
                previousAttemptTime = 4_000L,
                exitReason = null,
                exitTimestamp = null,
            )
        assertTrue(afterManualReset.allowed)
        assertTrue(afterManualReset.resetTriggered)
        assertEquals(1700000123L, store.readState().resetEpoch)
    }

    @Test
    fun windowExpirationPreventsFalseBlockingAcrossLongIntervals() = withGuardFile { file ->
        val store = RainCrashGuardStore(file, windowMs = 120_000L)
        store.beginAttempt(now = 1_000L, pid = 401, moduleVersion = 13, fingerprint = "fp1")
        store.beginAttempt(now = 10_000L, pid = 402, moduleVersion = 13, fingerprint = "fp1")
        store.beginAttempt(now = 20_000L, pid = 403, moduleVersion = 13, fingerprint = "fp1")
        assertEquals(2, store.readState().crashCount)

        // 120 秒以上空けて起動した場合は時間窓外のためクラッシュ計上されずブロックされない。
        val later = store.beginAttempt(now = 200_000L, pid = 404, moduleVersion = 13, fingerprint = "fp1")
        assertTrue(later.allowed)
        assertFalse(later.blocked)
    }
}

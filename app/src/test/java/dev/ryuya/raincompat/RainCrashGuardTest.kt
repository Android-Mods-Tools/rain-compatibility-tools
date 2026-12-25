package dev.ryuya.raincompat

import android.app.ActivityManager.RunningAppProcessInfo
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
        assertEquals(-1, afterModuleUpdate.previousPid)
        assertEquals(0L, afterModuleUpdate.previousAttemptTime)
        store.reconcileAttached(
            5_100L, 305, 14, 500L, "fp1", 0L, afterModuleUpdate.previousPid,
            afterModuleUpdate.previousAttemptTime, ApplicationExitInfo.REASON_CRASH, 4_500L,
        )
        assertEquals(0, store.readState().crashCount)

        // 2. OS OTA (Build.FINGERPRINT) 変化で自動解除
        file.delete()
        triggerBlock(store)
        val afterOta =
            store.beginAttempt(now = 5_000L, pid = 306, moduleVersion = 13, fingerprint = "fp2", hostVersion = 500L)
        assertTrue(afterOta.allowed)
        assertTrue(afterOta.resetTriggered)
        assertEquals(-1, afterOta.previousPid)
        assertEquals(0L, afterOta.previousAttemptTime)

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

    // PID ごとに 1 秒ずつ起動時刻を進め、起動から 100 ミリ秒後に終了情報を照合する。
    private fun RainCrashGuardStore.start(pid: Int) =
        beginAttempt(now = pid * 1_000L, pid = pid, moduleVersion = 18, fingerprint = "fp1")

    private fun RainCrashGuardStore.attach(
        pid: Int,
        attempt: RainCrashGuardStore.AttemptOutcome,
        reason: Int?,
        importance: Int? = null,
        timestamp: Long? = attempt.previousAttemptTime + 500L,
    ) =
        reconcileAttached(
            now = pid * 1_000L + 100L,
            pid = pid,
            moduleVersion = 18,
            hostVersion = 500L,
            fingerprint = "fp1",
            resetEpoch = 0L,
            previousPid = attempt.previousPid,
            previousAttemptTime = attempt.previousAttemptTime,
            exitReason = reason,
            exitTimestamp = timestamp,
            exitImportance = importance,
        )

    private fun assertProvisionalCleared(state: RainCrashGuardStore.GuardState) {
        assertEquals(-1, state.provisionalPid)
        assertEquals(0, state.provisionalPrevCrashCount)
        assertEquals(0L, state.provisionalPrevWindowStart)
        assertFalse(state.provisionalPrevBlocked)
    }

    @Test
    fun repeatedBenignExitsBeforeHealthyNeverAccumulate() {
        val reasons =
            listOf(
                ApplicationExitInfo.REASON_OTHER,
                ApplicationExitInfo.REASON_FREEZER,
                ApplicationExitInfo.REASON_USER_REQUESTED,
                ApplicationExitInfo.REASON_LOW_MEMORY,
                ApplicationExitInfo.REASON_MEMORY_LIMITER,
                ApplicationExitInfo.REASON_ANOMALY,
                ApplicationExitInfo.REASON_EXIT_SELF,
                ApplicationExitInfo.REASON_USER_STOPPED,
                ApplicationExitInfo.REASON_DEPENDENCY_DIED,
                ApplicationExitInfo.REASON_PERMISSION_CHANGE,
                ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
                ApplicationExitInfo.REASON_PACKAGE_UPDATED,
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
                ApplicationExitInfo.REASON_ANR,
            )
        for (reason in reasons) {
            withGuardFile { file ->
                val store = RainCrashGuardStore(file)
                store.start(1)
                for (pid in 2..5) {
                    val attempt = store.start(pid)
                    assertTrue(attempt.allowed)
                    assertEquals(1, store.readState().crashCount)
                    val outcome = store.attach(pid, attempt, reason, RunningAppProcessInfo.IMPORTANCE_CACHED)
                    assertTrue(outcome.allowed)
                    assertFalse(outcome.blocked)
                    assertFalse(outcome.unblocked)
                    val state = store.readState()
                    assertEquals("終了理由 $reason", 0, state.crashCount)
                    assertEquals(0L, state.windowStart)
                    assertEquals(-1, state.countedPid)
                    assertTrue(state.pending)
                    assertProvisionalCleared(state)
                }
            }
        }
    }

    @Test
    fun benignThirdExitRestoresTwoCrashesAndStartsCurrentAttempt() {
        for (reason in listOf(ApplicationExitInfo.REASON_OTHER, ApplicationExitInfo.REASON_FREEZER)) {
            withGuardFile { file ->
                val store = RainCrashGuardStore(file)
                store.start(1)
                store.attach(2, store.start(2), ApplicationExitInfo.REASON_CRASH)
                store.attach(3, store.start(3), ApplicationExitInfo.REASON_CRASH_NATIVE)
                val before = store.readState()
                assertEquals(2, before.crashCount)
                val attempt = store.start(4)
                assertTrue(attempt.blocked)
                assertFalse(store.readState().pending)

                val reopened = RainCrashGuardStore(file)
                val outcome = reopened.attach(4, attempt, reason)
                assertTrue(outcome.unblocked)
                assertTrue(outcome.allowed)
                assertFalse(outcome.blocked)
                assertFalse(outcome.resetTriggered)
                assertEquals(
                    before.copy(
                        pending = true,
                        lastPid = 4,
                        lastAttemptTime = 4_100L,
                        countedPid = -1,
                        consumedExitTime = 3_500L,
                    ),
                    reopened.readState(),
                )
                reopened.markHealthy(4)
                assertFalse(reopened.readState().pending)
            }
        }
    }

    @Test
    fun rollbackRestoresLegacyStateAcrossWindowBoundary() = withGuardFile { file ->
        checkNotNull(file.parentFile).mkdirs()
        file.writeText(
            """
            crash_count=2
            window_start=1000
            pending=true
            last_pid=3
            last_attempt_time=3000
            counted_pid=2
            consumed_exit_time=2500
            """.trimIndent(),
        )
        val store = RainCrashGuardStore(file, windowMs = 2_500L)
        assertProvisionalCleared(store.readState())
        // 前回の起動は時間窓内だが、最初のクラッシュからは時間窓を超えている。
        val attempt = store.start(4)
        assertEquals(1, store.readState().crashCount)
        assertEquals(4_000L, store.readState().windowStart)
        val outcome = store.attach(4, attempt, ApplicationExitInfo.REASON_OTHER, timestamp = null)
        assertTrue(outcome.allowed)
        assertFalse(outcome.unblocked)
        val state = store.readState()
        assertEquals(2, state.crashCount)
        assertEquals(1_000L, state.windowStart)
        assertEquals(2_500L, state.consumedExitTime)
        assertProvisionalCleared(state)
    }

    @Test
    fun confirmedCrashBlockSurvivesLaterBenignExit() = withGuardFile { file ->
        val store = RainCrashGuardStore(file)
        store.start(1)
        for (pid in 2..4) {
            val outcome = store.attach(pid, store.start(pid), ApplicationExitInfo.REASON_CRASH)
            assertEquals(pid - 1, store.readState().crashCount)
            assertEquals(pid == 4, outcome.blocked)
            assertProvisionalCleared(store.readState())
        }
        val attempt = store.start(5)
        assertTrue(attempt.blocked)
        val outcome = store.attach(5, attempt, ApplicationExitInfo.REASON_OTHER, timestamp = 4_500L)
        assertFalse(outcome.unblocked)
        assertFalse(outcome.allowed)
        assertTrue(outcome.blocked)
        assertEquals(3, store.readState().crashCount)
    }

    @Test
    fun postHealthyCrashesIncludeOnlyForegroundAnrs() = withGuardFile { file ->
        val store = RainCrashGuardStore(file)
        store.start(1)
        for (pid in 2..4) {
            store.markHealthy(pid - 1)
            val outcome =
                store.attach(
                    pid,
                    store.start(pid),
                    ApplicationExitInfo.REASON_ANR,
                    RunningAppProcessInfo.IMPORTANCE_CACHED,
                )
            assertTrue(outcome.allowed)
            assertEquals(0, store.readState().crashCount)
        }
        val reasons =
            listOf(
                ApplicationExitInfo.REASON_CRASH,
                ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_ANR,
            )
        reasons.forEachIndexed { index, reason ->
            val pid = 5 + index
            store.markHealthy(pid - 1)
            val attempt = store.start(pid)
            assertTrue(attempt.allowed)
            val outcome = store.attach(pid, attempt, reason, RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
            assertEquals(index == 2, outcome.blocked)
            assertEquals(index + 1, store.readState().crashCount)
            assertProvisionalCleared(store.readState())
        }
    }

    @Test
    fun anrAtVisibleOrUnknownImportanceIsACrash() {
        val reason = ApplicationExitInfo.REASON_ANR
        val visible = RunningAppProcessInfo.IMPORTANCE_VISIBLE
        for (importance in listOf(null, -1, 0, visible)) {
            assertTrue(RainCrashGuardStore.isCrashExit(reason, importance))
            assertFalse(RainCrashGuardStore.isBenignExit(reason, importance))
        }
        assertFalse(RainCrashGuardStore.isCrashExit(reason, visible + 1))
        assertTrue(RainCrashGuardStore.isBenignExit(reason, visible + 1))
    }

    @Test
    fun missingReasonRemainsProvisionalUntilUnknownExitConfirmsIt() = withGuardFile { file ->
        val store = RainCrashGuardStore(file)
        store.start(1)
        val attempt = store.start(2)
        store.attach(2, attempt, reason = null, timestamp = null)
        assertEquals(1, store.readState().provisionalPid)
        store.attach(2, attempt, ApplicationExitInfo.REASON_UNKNOWN)
        val confirmed = store.readState()
        assertEquals(1, confirmed.crashCount)
        assertEquals(1_500L, confirmed.consumedExitTime)
        assertProvisionalCleared(confirmed)
        store.attach(2, attempt, ApplicationExitInfo.REASON_CRASH)
        assertEquals(confirmed, store.readState())
    }

    @Test
    fun actualThirdCrashInsideWindowBlocksEvenWhenNextLaunchIsLate() = withGuardFile { file ->
        val store = RainCrashGuardStore(file, windowMs = 2_400L)
        store.start(1)
        store.attach(2, store.start(2), ApplicationExitInfo.REASON_CRASH)
        store.attach(3, store.start(3), ApplicationExitInfo.REASON_CRASH)
        val provisional = store.start(4)
        assertTrue(provisional.allowed)
        assertEquals(4_000L, store.readState().windowStart)
        val reopened = RainCrashGuardStore(file, windowMs = 2_400L)
        assertTrue(reopened.attach(4, provisional, ApplicationExitInfo.REASON_CRASH).blocked)
        val state = reopened.readState()
        assertEquals(1_500L, state.windowStart)
        assertEquals(3, state.crashCount)
        assertEquals(3_500L, state.consumedExitTime)
        assertFalse(state.pending)
        assertProvisionalCleared(state)
    }

    @Test
    fun delayedRestartCannotMoveFirstCrashIntoLaterTwoMinuteWindow() = withGuardFile { file ->
        val store = RainCrashGuardStore(file)
        store.start(1)
        fun launch(pid: Int, startTime: Long, exitTime: Long) {
            val attempt = store.beginAttempt(startTime, pid, 18, "fp1")
            val result = store.reconcileAttached(
                startTime + 50L, pid, 18, 500L, "fp1", 0L,
                attempt.previousPid, attempt.previousAttemptTime,
                ApplicationExitInfo.REASON_CRASH, exitTime,
            )
            assertTrue(result.allowed)
        }
        launch(2, 50_000L, 1_500L)
        launch(3, 110_000L, 51_000L)
        launch(4, 132_000L, 131_000L)
        assertEquals(1, store.readState().crashCount)
        assertEquals(131_000L, store.readState().windowStart)
    }

    @Test
    fun stalePidHistoryAndFutureExitsCannotUndoProvisionalCrash() = withGuardFile { file ->
        val store = RainCrashGuardStore(file)
        store.start(1)
        val attempt = store.start(2)
        val before = store.readState().copy(hostVersion = 500L)
        for (timestamp in listOf(999L, 3_000L)) {
            store.attach(2, attempt, ApplicationExitInfo.REASON_OTHER, timestamp = timestamp)
            assertEquals(before, store.readState())
        }
        assertFalse(store.markHealthy(1))
        assertTrue(store.markHealthy(2))
        assertFalse(store.markHealthy(2))
    }
}

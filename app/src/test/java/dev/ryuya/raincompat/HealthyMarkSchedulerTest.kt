package dev.ryuya.raincompat

import dev.ryuya.raincompat.payload.HealthyMarkScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthyMarkSchedulerTest {
    private var nowMs = 0L
    private val pending = mutableMapOf<Runnable, Long>()
    private val removed = mutableListOf<Runnable>()
    private val scheduler =
        HealthyMarkScheduler(
            worker = java.util.concurrent.Executor { it.run() },
            clock = { nowMs },
            postDelayed = { task, delayMs -> pending[task] = nowMs + delayMs },
            removeCallbacks = { task ->
                removed.add(task)
                pending.remove(task)
            },
        )

    private fun runNext() {
        val (task, timeMs) = pending.entries.single()
        pending.remove(task)
        nowMs = timeMs
        task.run()
    }

    @Test
    fun earlyActivityReplacesFallbackAndIgnoresStaleCallback() {
        scheduler.schedule(10_000L) { error("差し替え前の予約が実行された") }
        val fallback = pending.keys.single()
        var marks = 0
        nowMs = 1_000L
        scheduler.schedule(5_000L) {
            marks++
            true
        }

        assertSame(fallback, removed.single())
        assertEquals(6_000L, pending.values.single())
        // 取り消し直前にキューから取り出された場合も、新しい予約を妨げない。
        fallback.run()
        runNext()
        fallback.run()
        assertEquals(1, marks)
    }

    @Test
    fun equalOrLaterActivityDeadlineKeepsFallback() {
        scheduler.schedule(10_000L) { true }
        val fallback = pending.keys.single()
        for (timeMs in listOf(5_000L, 6_000L)) {
            nowMs = timeMs
            scheduler.schedule(5_000L) { error("既存の予約が上書きされた") }
            assertTrue(removed.isEmpty())
            assertSame(fallback, pending.keys.single())
            assertEquals(10_000L, pending.values.single())
        }
        runNext()
    }

    @Test
    fun successfulMarkPreventsFurtherScheduling() {
        scheduler.schedule(5_000L) { true }
        runNext()
        scheduler.schedule(5_000L) { error("完了後に再実行された") }
        assertTrue(pending.isEmpty())
    }

    @Test
    fun blockedMarkCanBeScheduledAgainAfterUnblocking() {
        var blocked = true
        var attempts = 0
        val mark = {
            attempts++
            !blocked
        }
        scheduler.schedule(5_000L, mark)
        runNext()
        blocked = false
        scheduler.schedule(5_000L, mark)
        runNext()
        scheduler.schedule(5_000L, mark)
        assertEquals(2, attempts)
        assertTrue(pending.isEmpty())
    }

    @Test
    fun cancelInvalidatesPendingCallbackAndAllowsRescheduling() {
        scheduler.schedule(10_000L) { error("取り消した予約が実行された") }
        val cancelled = pending.keys.single()
        scheduler.cancel()
        assertSame(cancelled, removed.single())
        assertTrue(pending.isEmpty())
        cancelled.run()

        scheduler.schedule(10_000L) { true }
        runNext()
    }

    @Test
    fun timerOnlyDispatchesAndCancelledWorkCannotMarkHealthy() {
        val queued = mutableListOf<Runnable>()
        val deferred = HealthyMarkScheduler(
            clock = { nowMs },
            worker = java.util.concurrent.Executor { queued.add(it) },
            postDelayed = { task, delay -> pending[task] = nowMs + delay },
            removeCallbacks = { pending.remove(it) },
        )
        var calls = 0
        deferred.schedule(10L) { ++calls > 0 }
        runNext()
        assertEquals(0, calls)
        deferred.cancel()
        queued.removeAt(0).run()
        assertEquals(0, calls)
        deferred.schedule(10L) { calls++; false }
        runNext()
        queued.removeAt(0).run()
        deferred.schedule(10L) { calls++; true }
        runNext()
        queued.removeAt(0).run()
        deferred.schedule(10L) { error("保存済み") }
        assertEquals(2, calls)
        assertTrue(pending.isEmpty())
    }
}

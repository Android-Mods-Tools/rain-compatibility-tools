package dev.ryuya.raincompat

import dev.ryuya.raincompat.CacheCoordinator.Action
import dev.ryuya.raincompat.CacheCoordinator.Output
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Test

class CacheCoordinatorTest {
    private val work = ArrayDeque<Runnable>()
    private val main = ArrayDeque<Runnable>()
    private val coordinator = CacheCoordinator(
        Executor { work.addLast(it) },
        Executor { main.addLast(it) },
    )

    @Test
    fun recreationCannotStartASecondOperationOrLoseTheFirstResult() {
        val oldScreen = mutableListOf<Action?>()
        val observeOld: () -> Unit = { oldScreen.add(coordinator.active) }
        coordinator.observe(observeOld)
        coordinator.submit(Action.ENABLE) { Output() }
        coordinator.detach(observeOld)
        val newScreen = mutableListOf<Action?>()
        val observeNew: () -> Unit = { newScreen.add(coordinator.active) }
        coordinator.observe(observeNew)
        coordinator.submit(Action.RESTORE) { error("二重実行") }
        assertEquals(1, work.size)
        work.removeFirst().run()
        assertEquals(Action.ENABLE, coordinator.active)
        coordinator.detach(observeNew)
        main.removeFirst().run()
        assertEquals(listOf(null, Action.ENABLE), oldScreen)
        assertEquals(listOf(Action.ENABLE), newScreen)
        assertTrue(coordinator.syncedPayload)
        var result: CacheCoordinator.Completion? = null
        coordinator.observe { result = coordinator.takeCompletion() }
        assertEquals(Action.ENABLE, result?.action)
        assertTrue(result?.result?.isSuccess == true)
        assertNull(coordinator.takeCompletion())
    }

    @Test
    fun failedAutomaticUpdateCanRetryAndOnlySuccessMarksSyncComplete() {
        coordinator.submit(Action.SYNC) { error("適用失敗") }
        work.removeFirst().run()
        assertFalse(coordinator.syncedPayload)
        main.removeFirst().run()
        assertNull(coordinator.active)
        assertFalse(coordinator.syncedPayload)
        assertTrue(checkNotNull(coordinator.takeCompletion()).result.isFailure)
        coordinator.submit(Action.SYNC) { Output() }
        work.removeFirst().run()
        main.removeFirst().run()
        assertTrue(checkNotNull(coordinator.takeCompletion()).result.isSuccess)
        assertTrue(coordinator.syncedPayload)
    }
}

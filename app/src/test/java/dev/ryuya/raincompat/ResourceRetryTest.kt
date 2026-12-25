package dev.ryuya.raincompat

import dev.ryuya.raincompat.payload.RainBackgroundTrimPolicy
import dev.ryuya.raincompat.payload.ResourceRetry
import dev.ryuya.raincompat.payload.RetryPolicyRuntime
import dev.ryuya.raincompat.payload.TrimResult
import java.lang.reflect.InvocationTargetException
import org.junit.Assert.*
import org.junit.Test

class ResourceRetryTest {
    private var result: Any? = null
    private var throwable: Throwable? = null
    private var event: String? = null

    @Test
    fun onlyMissingActivityResourcesAreRetried() {
        assertFalse(ResourceRetry.shouldRetry(true, false, Any()))
        assertFalse(ResourceRetry.shouldRetry(true, true, null))
        assertFalse(ResourceRetry.shouldRetry(false, false, null))
        assertTrue(ResourceRetry.shouldRetry(true, false, null))
    }

    @Test
    fun fallbackUsesSameResultAndRetriesOnlyOnce() {
        val resource = Any()
        var calls = 0
        ResourceRetry.applyToHook(
            original = { calls++; resource },
            setResult = { result = it },
            setThrowable = { throwable = it },
            report = { event = it },
            recover = { it.call(); error("更新版の内部エラー") },
            reject = {},
            fallback = { it.call() },
        )
        assertSame(resource, result)
        assertNull(throwable)
        assertEquals(1, calls)
        assertEquals("repaired", event)
    }

    @Test
    fun persistentFailureDoesNotLoopOrInventResources() {
        var calls = 0
        RetryPolicyRuntime.recover(
            original = { calls++; null },
            setResult = { result = it },
            setThrowable = { throwable = it },
            report = { event = it },
        )
        assertNull(result)
        assertNull(throwable)
        assertEquals(1, calls)
        assertEquals("retry_failed", event)
    }

    @Test
    fun originalExceptionIsDeliveredThroughSetThrowableEvenIfReportingFails() {
        val cause = IllegalStateException("framework failure")
        RetryPolicyRuntime.recover(
            original = { throw InvocationTargetException(cause) },
            setResult = { result = it },
            setThrowable = { throwable = it },
            report = { event = it; error("診断エラー") },
        )
        assertSame(cause, throwable)
        assertNull(result)
        assertEquals("retry_threw", event)
    }

    @Test
    fun replacementCannotHideOriginalExceptionOrForwardItsOwn() {
        val cause = AssertionError("framework failure")
        ResourceRetry.applyToHook<Any>(
            original = { throw InvocationTargetException(cause) },
            setResult = { result = it },
            setThrowable = { throwable = it },
            report = { event = it },
            recover = { runCatching { it.call() }.getOrNull() },
            reject = {},
            fallback = { it.call() },
        )
        assertSame(cause, throwable)
        throwable = null
        ResourceRetry.applyToHook<Any>(
            original = { null },
            setResult = { result = it },
            setThrowable = { throwable = it },
            report = { event = it },
            recover = { throw InvocationTargetException(cause) },
            reject = {},
            fallback = { error("内部エラー") },
        )
        assertNull(throwable)
        assertNull(result)
        assertEquals("retry_internal_error", event)
    }

    @Test
    fun backgroundTrimSkipsUncertainVisibility() {
        assertTrue(RainBackgroundTrimPolicy.shouldTrim(0) { false })
        assertFalse(RainBackgroundTrimPolicy.shouldTrim(1) { false })
        assertFalse(RainBackgroundTrimPolicy.shouldTrim(0) { true })
        assertFalse(RainBackgroundTrimPolicy.shouldTrim(0) { error("可視性不明") })
        assertFalse(RainBackgroundTrimPolicy.shouldTrim(0) { throw LinkageError() })
    }

    @Test
    fun trimEventRequiresActualSuccess() {
        val success = TrimResult.SUCCESS
        val missing = TrimResult.UNSUPPORTED
        val failed = TrimResult.FAILED
        assertEquals("bg_memory_trimmed", RainBackgroundTrimPolicy.event(success, success))
        assertEquals("bg_memory_trim_partial", RainBackgroundTrimPolicy.event(success, failed))
        assertEquals("bg_memory_trim_partial", RainBackgroundTrimPolicy.event(missing, success))
        assertEquals("bg_memory_trim_unsupported", RainBackgroundTrimPolicy.event(missing, missing))
        assertEquals("bg_memory_trim_failed", RainBackgroundTrimPolicy.event(failed, missing))
        assertEquals("bg_memory_trim_failed", RainBackgroundTrimPolicy.event(failed, failed))
    }
}

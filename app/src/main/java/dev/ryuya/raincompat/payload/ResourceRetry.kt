package dev.ryuya.raincompat.payload

import java.lang.reflect.InvocationTargetException
import java.util.concurrent.Callable

/** 元メソッドの例外だけをフックの戻り値に反映し、補修ロジックの失敗とは区別する。 */
internal object ResourceRetry {
    fun shouldRetry(creatingActivity: Boolean, hasThrowable: Boolean, result: Any?): Boolean =
        creatingActivity && !hasThrowable && result == null

    fun <T : Any> applyToHook(
        original: () -> T?,
        setResult: (T) -> Unit,
        setThrowable: (Throwable) -> Unit,
        report: (String) -> Unit,
        recover: (Callable<T?>) -> T?,
        reject: (Throwable) -> Unit,
        fallback: (Callable<T?>) -> T?,
    ) {
        val callerThread = Thread.currentThread()
        var open = true
        var attempted: Result<T?>? = null
        var originalFailure: Throwable? = null
        val retry = Callable {
            check(Thread.currentThread() === callerThread && open)
            val result = attempted ?: runCatching {
                try {
                    original()
                } catch (error: InvocationTargetException) {
                    originalFailure = error.cause ?: error
                    throw error
                }
            }.also { attempted = it }
            result.getOrThrow()
        }
        val event = try {
            val recovered = try {
                val result = recover(retry)
                check(result == null || result === attempted?.getOrNull())
                result
            } catch (error: Throwable) {
                attempted?.exceptionOrNull()?.let { throw it }
                reject(error)
                fallback(retry)
            }
            // 更新された実装が例外を捕捉しても元メソッドの失敗を失わない。
            attempted?.exceptionOrNull()?.let { throw it }
            if (attempted == null) return
            if (recovered == null) "retry_failed" else {
                setResult(recovered)
                "repaired"
            }
        } catch (_: Throwable) {
            val cause = originalFailure
            if (cause == null) "retry_internal_error" else {
                setThrowable(cause)
                "retry_threw"
            }
        } finally {
            open = false
        }
        runCatching { report(event) }.getOrDefault(Unit)
    }
}

package dev.ryuya.raincompat

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** 画面の再生成をまたぐ一連の処理。購読、開始、完了通知はメインスレッドに限定する。 */
internal class CacheCoordinator(private val worker: Executor, private val main: Executor) {
    enum class Action { ENABLE, RESTORE, SYNC, DIAGNOSTICS, RESET }

    data class Output(val diagnostics: String? = null, val reset: CacheInstaller.GuardReset? = null)
    data class Completion(val action: Action, val result: Result<Output>)

    private val observers = mutableSetOf<() -> Unit>()
    private var completion: Completion? = null
    internal var syncedPayload = false
        private set
    var active: Action? = null
        private set

    fun observe(observer: () -> Unit) {
        observers.add(observer)
        observer()
    }

    fun detach(observer: () -> Unit) {
        observers.remove(observer)
    }

    fun takeCompletion(): Completion? = completion.also { completion = null }

    fun syncIfNeeded(context: Context) {
        if (completion != null || active != null || !CacheInstaller.isSupportedProfile()) return
        val settings = context.getSharedPreferences("settings", 0)
        if (syncedPayload && !settings.contains("pending_sha")) return
        if (CacheInstaller.needsSync(settings)) start(context, Action.SYNC)
    }

    fun start(context: Context, action: Action) {
        if (!CacheInstaller.isSupportedProfile()) return
        val app = context.applicationContext
        submit(action) {
            val installer = CacheInstaller(app)
            when (action) {
                Action.DIAGNOSTICS -> Output(diagnostics = formatDiagnostics(app, installer.diagnostics()))
                Action.RESET -> Output(reset = installer.resetCrashGuard())
                else -> {
                    if (action == Action.SYNC) installer.synchronizePayload()
                    else installer.apply(action == Action.ENABLE)
                    Output()
                }
            }
        }
    }

    internal fun submit(action: Action, operation: () -> Output) {
        if (active != null || completion != null) return
        active = action
        observers.toList().forEach { it() }
        worker.execute {
            val result = runCatching(operation)
            main.execute {
                if (action == Action.SYNC || action == Action.ENABLE || action == Action.RESTORE) {
                    syncedPayload = result.isSuccess
                }
                active = null
                completion = Completion(action, result)
                observers.toList().forEach { it() }
            }
        }
    }

    companion object {
        val shared by lazy {
            val handler = Handler(Looper.getMainLooper())
            CacheCoordinator(
                ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue()),
                Executor { handler.post(it) },
            )
        }
    }
}

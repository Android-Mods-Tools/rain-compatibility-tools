package dev.ryuya.raincompat.payload

import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.ryuya.raincompat.BuildConfig
import dev.ryuya.xposedkit.CancelHandle
import dev.ryuya.xposedkit.InlineDeoptimizer
import dev.ryuya.xposedkit.ProcessGuards
import java.lang.reflect.Member
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** 最も早い予約だけを保持し、起動の安定を記録できた時点で予約を終了する。 */
internal class HealthyMarkScheduler(
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val worker: Executor,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val removeCallbacks: (Runnable) -> Unit,
) {
    private var completed = false
    private var pendingRunnable: Runnable? = null
    private var scheduledAtMs = 0L

    @Synchronized
    fun schedule(delayMs: Long, action: () -> Boolean) {
        if (completed) return
        val targetAtMs = clock() + delayMs
        if (pendingRunnable != null && targetAtMs >= scheduledAtMs) return

        pendingRunnable?.let(removeCallbacks)
        val task =
            object : Runnable {
                override fun run() {
                    synchronized(this@HealthyMarkScheduler) {
                        // キューから取り出された直後に取り消された古い予約も無視する。
                        if (pendingRunnable !== this || completed) return
                    }
                    val scheduled = this
                    worker.execute {
                        synchronized(this@HealthyMarkScheduler) {
                            if (pendingRunnable !== scheduled || completed) return@execute
                        }
                        // 同期書き込み中もメインスレッドの予約や取り消しを妨げない。
                        val saved = runCatching(action).getOrDefault(false)
                        synchronized(this@HealthyMarkScheduler) {
                            if (pendingRunnable === scheduled) {
                                pendingRunnable = null
                                completed = saved
                            }
                        }
                    }
                }
            }
        pendingRunnable = task
        scheduledAtMs = targetAtMs
        postDelayed(task, delayMs)
    }

    @Synchronized
    fun cancel() {
        pendingRunnable?.let(removeCallbacks)
        pendingRunnable = null
    }
}

/**
 * Rain 内蔵の既存 LSPatch 上で動作するペイロードエントリポイント。
 * 起動クラッシュ保護（RainCrashGuardStore）により、連続クラッシュ時は自動的にフックを抑止してストック動作へフォールバックする。
 */
class RainResourceHook : IXposedHookLoadPackage {
    private val creatingActivity = ThreadLocal<Boolean>()
    private var firstActivity = true
    private val recoveryCleanups = mutableListOf<CancelHandle>()
    private val recoveryInstalled = AtomicBoolean(false)
    private val healthyScheduler by lazy {
        val handler = Handler(Looper.getMainLooper())
        HealthyMarkScheduler(
            worker = payloadWorker,
            postDelayed = { task, delayMs -> handler.postDelayed(task, delayMs) },
            removeCallbacks = handler::removeCallbacks,
        )
    }
    @Volatile private var guardStore: RainCrashGuardStore? = null
    @Volatile private var guardBlocked = false

    override fun handleLoadPackage(param: XC_LoadPackage.LoadPackageParam) {
        if (
            param.packageName != TARGET ||
                !ProcessGuards.isEligibleAppProcess(
                    packageName = param.packageName,
                    processName = param.processName,
                    // LSPatch の実装によって異なる isFirstApplication には依存しない。
                    isFirstPackage = true,
                    requireMainProcess = true,
                ) ||
                Build.VERSION.SDK_INT < 36
        )
            return

        val pid = Process.myPid()
        val fingerprint = RainCrashGuardStore.currentFingerprint()
        val initialAttempt = runCatching {
            val file = RainCrashGuardStore.guardFileFromAppInfo(param.appInfo) ?: return@runCatching null
            val store = RainCrashGuardStore(file)
            guardStore = store
            store.beginAttempt(System.currentTimeMillis(), pid, BuildConfig.VERSION_CODE, fingerprint)
        }.onFailure {
            Log.w(TAG, "CrashGuard pre-check failed: ${it.javaClass.simpleName}")
        }.getOrNull()
        guardBlocked = initialAttempt?.blocked == true
        val initialSetup = if (initialAttempt?.allowed == true) installRecoveryHooks() else null
        val attached = AtomicBoolean(false)
        try {
            XposedBridge.hookMethod(
                Application::class.java.getDeclaredMethod("attach", Context::class.java),
                object : XC_MethodHook() {
                    override fun afterHookedMethod(call: MethodHookParam) {
                        if (call.hasThrowable()) return
                        val context = call.args[0] as? Context ?: return
                        if (context.packageName != TARGET || !attached.compareAndSet(false, true)) return
                        val history = RainCrashGuardStore.exitHistory(context)
                        try {
                            val store = if (initialAttempt != null) checkNotNull(guardStore)
                            else RainCrashGuardStore(RainCrashGuardStore.guardFileFromContext(context))
                                .also { guardStore = it }
                            val resetEpoch = RainCrashGuardStore.queryResetEpoch(context)
                            val hostVersion = RainCrashGuardStore.hostVersionCode(context)
                            // 早期に DE が未確定、または保存に失敗した場合だけ、ここで一度記録する。
                            val attempt = initialAttempt ?: store.beginAttempt(
                                System.currentTimeMillis(), pid, BuildConfig.VERSION_CODE,
                                fingerprint, hostVersion, resetEpoch,
                            )
                            guardBlocked = attempt.blocked
                            val previousExit =
                                if (attempt.previousPid > 0 && attempt.previousPid != pid) {
                                    history.value.firstOrNull { it.pid == attempt.previousPid }
                                } else null
                            val outcome = store.reconcileAttached(
                                now = System.currentTimeMillis(),
                                pid = pid,
                                moduleVersion = BuildConfig.VERSION_CODE,
                                hostVersion = hostVersion,
                                fingerprint = fingerprint,
                                resetEpoch = resetEpoch,
                                previousPid = attempt.previousPid,
                                previousAttemptTime = attempt.previousAttemptTime,
                                exitReason = previousExit?.reason,
                                exitTimestamp = previousExit?.timestamp,
                                exitImportance = previousExit?.importance,
                            )
                            Diagnostics.attach(context, history)
                            if (attempt.resetTriggered || outcome.resetTriggered || outcome.unblocked) {
                                Diagnostics.event("crash_guard_reset")
                            }
                            guardBlocked = outcome.blocked
                            if (guardBlocked) {
                                removeRecoveryHooks()
                                Diagnostics.event("crash_guard_blocked")
                                Diagnostics.report(context, "blocked")
                                Log.w(TAG, "CRASH_GUARD_BLOCKED active; hooks suppressed")
                                return
                            }

                            val setup = initialSetup ?: installRecoveryHooks()
                            if (setup == "ready") RetryPolicyRuntime.start(context)
                            (call.thisObject as? Application)?.let { RainBackgroundMemoryTrim.install(it) }
                            scheduleHealthyMark(pid, FALLBACK_HEALTHY_DELAY_MS)
                            Diagnostics.report(context, setup)
                            if (setup != "ready") Diagnostics.event(setup)
                            Log.i(TAG, "Recovery setup: $setup")
                        } catch (error: Throwable) {
                            removeRecoveryHooks()
                            Diagnostics.report(context, if (guardBlocked) "blocked" else "setup_failed")
                            Log.e(TAG, "Recovery setup failed", error)
                        }
                    }
                },
            )
        } catch (error: Throwable) {
            removeRecoveryHooks()
            Log.e(TAG, "Application.attach hook unavailable; partial hooks removed", error)
        }
    }

    @Synchronized
    private fun installRecoveryHooks(): String {
        if (recoveryInstalled.get()) return "ready"
        val cleanups = mutableListOf<CancelHandle>()
        var frameworkMatched = false
        try {
            val contextImpl =
                Class.forName(
                    RainPayloadDexBindings.className(
                        "rain_resource_retry",
                        "contextImpl",
                        "android.app.ContextImpl",
                    ),
                )
            val activityThread =
                Class.forName(
                    RainPayloadDexBindings.className(
                        "rain_resource_retry",
                        "activityThread",
                        "android.app.ActivityThread",
                    ),
                )
            val activity =
                contextImpl.getDeclaredMethod(
                    "createActivityContext",
                    activityThread,
                    Class.forName(
                        RainPayloadDexBindings.className(
                            "rain_resource_retry",
                            "loadedApk",
                            "android.app.LoadedApk",
                        ),
                    ),
                    ActivityInfo::class.java,
                    IBinder::class.java,
                    Int::class.javaPrimitiveType,
                    Configuration::class.java,
                )
            val resources =
                Class.forName(
                        RainPayloadDexBindings.className(
                            "rain_resource_retry",
                            "resourcesManager",
                            "android.app.ResourcesManager",
                        ),
                    )
                    .getDeclaredMethod(
                        "createBaseTokenResources",
                        IBinder::class.java,
                        String::class.java,
                        Array<String>::class.java,
                        Array<String>::class.java,
                        Array<String>::class.java,
                        Array<String>::class.java,
                        Int::class.javaPrimitiveType,
                        Configuration::class.java,
                        Class.forName(
                            RainPayloadDexBindings.className(
                                "rain_resource_retry",
                                "compatInfo",
                                "android.content.res.CompatibilityInfo",
                            ),
                        ),
                        ClassLoader::class.java,
                        List::class.java,
                    )
            check(
                resources.returnType == Resources::class.java && activity.returnType == contextImpl,
            )
            frameworkMatched = true
            deoptimizeLegacyClasses(contextImpl, resources.declaringClass, activityThread)
            val resourcesHook =
                XposedBridge.hookMethod(
                    resources,
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(call: MethodHookParam) {
                            if (
                                guardBlocked || !ResourceRetry.shouldRetry(
                                    creatingActivity.get() == true, call.hasThrowable(), call.result,
                                )
                            )
                                return
                            RetryPolicyRuntime.recover(
                                original = {
                                    XposedBridge.invokeOriginalMethod(
                                        resources, call.thisObject, call.args,
                                    ) as Resources?
                                },
                                setResult = { call.result = it },
                                setThrowable = { cause -> call.throwable = cause },
                                report = { state ->
                                    Log.w(TAG, "RESOURCE_RETRY state=$state")
                                    Diagnostics.event(state)
                                },
                            )
                        }
                    },
                )
            checkNotNull(resourcesHook)
            cleanups.add(CancelHandle { resourcesHook.unhook() })
            val activityHook =
                XposedBridge.hookMethod(
                    activity,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(call: MethodHookParam) {
                            if (guardBlocked) return
                            call.setObjectExtra("raincompat.previous", creatingActivity.get())
                            creatingActivity.set(
                                (call.args[2] as? ActivityInfo)?.packageName == TARGET,
                            )
                            if (firstActivity) Diagnostics.event("activity_creation_started")
                        }

                        override fun afterHookedMethod(call: MethodHookParam) {
                            if (guardBlocked) return
                            if (firstActivity) {
                                Diagnostics.event(
                                    if (call.hasThrowable()) "activity_creation_threw"
                                    else "activity_context_created",
                                )
                                firstActivity = false
                                if (!call.hasThrowable()) {
                                    scheduleHealthyMark(Process.myPid(), ACTIVITY_HEALTHY_DELAY_MS)
                                }
                            }
                            val previous = call.getObjectExtra("raincompat.previous") as? Boolean
                            if (previous == null) creatingActivity.remove()
                            else creatingActivity.set(previous)
                        }
                    },
                )
            checkNotNull(activityHook)
            cleanups.add(CancelHandle { activityHook.unhook() })
            recoveryCleanups.addAll(cleanups)
            recoveryInstalled.set(true)
            return "ready"
        } catch (error: Throwable) {
            cleanups.asReversed().forEach { runCatching { it.cancel() }.getOrDefault(Unit) }
            recoveryInstalled.set(false)
            Log.e(TAG, "Recovery hooks unavailable; partial hooks removed", error)
            return if (frameworkMatched) "setup_failed" else "unsupported"
        }
    }

    /** 旧ブリッジが対応する場合のみ最適化を解除し、個別の失敗後も残りの処理を続ける。 */
    private fun deoptimizeLegacyClasses(vararg classes: Class<*>) {
        runCatching {
            val deoptimize =
                XposedBridge::class.java.getDeclaredMethod("deoptimizeMethod", Member::class.java)
            for (executable in InlineDeoptimizer.classExecutables(*classes)) {
                runCatching {
                    if (deoptimize.invoke(null, executable) == false) logDeoptFailure(null)
                }.onFailure(::logDeoptFailure)
            }
        }.onFailure(::logDeoptFailure)
    }

    private fun logDeoptFailure(error: Throwable?) {
        if (!deoptFailureLogged.compareAndSet(false, true)) return
        val reason = (error?.cause ?: error)?.javaClass?.simpleName ?: "returned false"
        Log.w(TAG, "Legacy deoptimization failed: $reason")
    }

    @Synchronized
    private fun removeRecoveryHooks() {
        recoveryCleanups.asReversed().forEach { runCatching { it.cancel() }.getOrDefault(Unit) }
        recoveryCleanups.clear()
        recoveryInstalled.set(false)
        healthyScheduler.cancel()
    }

    /** 起動直後の安定動作を確認した後にのみ healthy() を記録する。 */
    private fun scheduleHealthyMark(pid: Int, delayMs: Long) {
        healthyScheduler.schedule(delayMs) {
            if (guardBlocked) return@schedule false
            val store = guardStore ?: return@schedule false
            store.markHealthy(pid)
        }
    }

    companion object {
        private val deoptFailureLogged = AtomicBoolean(false)
        private const val TARGET = "dev.raincord.app"
        private const val TAG = "RainCompat"
        private const val ACTIVITY_HEALTHY_DELAY_MS = 5_000L
        private const val FALLBACK_HEALTHY_DELAY_MS = 10_000L
    }
}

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
import android.util.Log
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.ryuya.raincompat.BuildConfig
import dev.ryuya.xposedkit.InlineDeoptimizer
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Member
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Rain 内蔵の既存 LSPatch 上で動作するペイロードエントリポイント。
 * 起動クラッシュ保護（RainCrashGuardStore）により、連続クラッシュ時は自動的にフックを抑止してストック動作へフォールバックする。
 */
class RainResourceHook : IXposedHookLoadPackage {
    private val creatingActivity = ThreadLocal<Boolean>()
    private var firstActivity = true
    private val recoveryHandles = mutableListOf<XC_MethodHook.Unhook>()
    private val recoveryInstalled = AtomicBoolean(false)
    private val healthyScheduled = AtomicBoolean(false)
    @Volatile private var guardStore: RainCrashGuardStore? = null
    @Volatile private var guardBlocked = false

    override fun handleLoadPackage(param: XC_LoadPackage.LoadPackageParam) {
        if (
            param.packageName != TARGET ||
                param.processName != TARGET ||
                Build.VERSION.SDK_INT < 36
        )
            return

        val pid = Process.myPid()
        val now = System.currentTimeMillis()
        val initialStore =
            RainCrashGuardStore.guardFileFromAppInfo(param.appInfo)?.let { RainCrashGuardStore(it) }
        guardStore = initialStore
        val initialAttempt =
            runCatching {
                initialStore?.beginAttempt(
                    now = now,
                    pid = pid,
                    moduleVersion = BuildConfig.VERSION_CODE,
                    fingerprint = RainCrashGuardStore.currentFingerprint(),
                )
            }.onFailure { error ->
                Log.w(TAG, "CrashGuard pre-check failed: ${error.javaClass.simpleName}")
            }.getOrNull()

        val initialAllowed = initialAttempt?.allowed ?: true
        guardBlocked = !initialAllowed

        if (initialAllowed) {
            installRecoveryHooks()
        } else {
            Log.w(TAG, "CRASH_GUARD_BLOCKED skipping recovery hooks on load; stock fallback active")
        }

        // Application.attach は診断ログ記録・ApplicationExitInfo 照合・手動リセット検出のため常に軽量にフックする。
        try {
            XposedBridge.hookMethod(
                Application::class.java.getDeclaredMethod("attach", Context::class.java),
                object : XC_MethodHook() {
                    override fun afterHookedMethod(call: MethodHookParam) {
                        if (call.hasThrowable()) return
                        val baseContext = call.args[0] as? Context ?: return
                        Diagnostics.attach(baseContext)
                        if (initialAttempt?.resetTriggered == true) {
                            Diagnostics.event("crash_guard_reset")
                        }

                        val store =
                            guardStore ?: RainCrashGuardStore(
                                RainCrashGuardStore.guardFileFromContext(baseContext),
                            ).also { guardStore = it }
                        val resetEpoch = RainCrashGuardStore.queryResetEpoch(baseContext)
                        val hostVersion = RainCrashGuardStore.hostVersionCode(baseContext)
                        val previousPid = initialAttempt?.previousPid ?: -1
                        val previousAttemptTime = initialAttempt?.previousAttemptTime ?: 0L
                        val previousExit =
                            RainCrashGuardStore.findPreviousExit(baseContext, previousPid)
                        val outcome =
                            runCatching {
                                store.reconcileAttached(
                                    now = System.currentTimeMillis(),
                                    pid = pid,
                                    moduleVersion = BuildConfig.VERSION_CODE,
                                    hostVersion = hostVersion,
                                    fingerprint = RainCrashGuardStore.currentFingerprint(),
                                    resetEpoch = resetEpoch,
                                    previousPid = previousPid,
                                    previousAttemptTime = previousAttemptTime,
                                    exitReason = previousExit?.reason,
                                    exitTimestamp = previousExit?.timestamp,
                                    exitImportance = previousExit?.importance,
                                )
                            }.getOrNull()

                        if (outcome?.resetTriggered == true || outcome?.unblocked == true) {
                            if (outcome.resetTriggered) Diagnostics.event("crash_guard_reset")
                            guardBlocked = false
                            if (!recoveryInstalled.get()) {
                                installRecoveryHooks()
                            }
                        }

                        if (outcome?.blocked == true || guardBlocked) {
                            guardBlocked = true
                            removeRecoveryHooks()
                            Diagnostics.event("crash_guard_blocked")
                            RainCrashGuardStore.reportState(baseContext, "blocked")
                            Log.w(TAG, "CRASH_GUARD_BLOCKED active; hooks suppressed")
                            return
                        }

                        RetryPolicyRuntime.start(baseContext)
                        (call.thisObject as? Application)?.let { app ->
                            RainBackgroundMemoryTrim.install(app)
                        }
                        scheduleHealthyMark(pid, FALLBACK_HEALTHY_DELAY_MS)
                        Log.i(TAG, "READY existing LSPatch; resource retry and bg trim installed")
                    }
                },
            )
        } catch (error: Throwable) {
            removeRecoveryHooks()
            Log.e(TAG, "Application.attach hook unavailable; partial hooks removed", error)
        }
    }

    private fun installRecoveryHooks() {
        if (!recoveryInstalled.compareAndSet(false, true)) return
        val handles = mutableListOf<XC_MethodHook.Unhook>()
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
            deoptimizeLegacyClasses(contextImpl, resources.declaringClass, activityThread)
            handles +=
                XposedBridge.hookMethod(
                    resources,
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(call: MethodHookParam) {
                            if (
                                guardBlocked ||
                                    call.hasThrowable() ||
                                    creatingActivity.get() != true ||
                                    call.result != null
                            )
                                return
                            val result =
                                RetryPolicyRuntime.recover(
                                    {
                                        try {
                                            XposedBridge.invokeOriginalMethod(
                                                resources,
                                                call.thisObject,
                                                call.args,
                                            ) as Resources?
                                        } catch (error: InvocationTargetException) {
                                            throw (error.cause ?: error)
                                        }
                                    },
                                    { recovered ->
                                        val state = if (recovered) "repaired" else "retry_failed"
                                        Log.w(TAG, "RESOURCE_RETRY state=$state")
                                        Diagnostics.event(state)
                                    },
                                )
                            if (result != null) call.result = result
                        }
                    },
                )
            handles +=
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
            synchronized(recoveryHandles) { recoveryHandles.addAll(handles) }
        } catch (error: Throwable) {
            handles.asReversed().forEach { it.unhook() }
            recoveryInstalled.set(false)
            Log.e(TAG, "Unsupported framework; partial hooks removed", error)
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

    private fun removeRecoveryHooks() {
        synchronized(recoveryHandles) {
            recoveryHandles.asReversed().forEach { runCatching { it.unhook() } }
            recoveryHandles.clear()
        }
        recoveryInstalled.set(false)
    }

    /** 起動直後の安定動作を確認した後にのみ healthy() を記録する。 */
    private fun scheduleHealthyMark(pid: Int, delayMs: Long) {
        if (!healthyScheduled.compareAndSet(false, true)) return
        Handler(Looper.getMainLooper()).postDelayed(
            {
                if (!guardBlocked) {
                    runCatching { guardStore?.markHealthy(pid) }
                }
            },
            delayMs,
        )
    }

    companion object {
        private val deoptFailureLogged = AtomicBoolean(false)
        private const val TARGET = "dev.raincord.app"
        private const val TAG = "RainCompat"
        private const val ACTIVITY_HEALTHY_DELAY_MS = 5_000L
        private const val FALLBACK_HEALTHY_DELAY_MS = 10_000L
    }
}

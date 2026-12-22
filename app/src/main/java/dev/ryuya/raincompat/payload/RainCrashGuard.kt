package dev.ryuya.raincompat.payload

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import dev.ryuya.xposedkit.CrashGuardPolicy
import dev.ryuya.xposedkit.CrashGuardState
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Rain ホストプロセス向けの起動クラッシュ保護（CrashGuard）。
 * DE ストレージ配下の専用ファイルへ原子的に起動状態を永続化し、
 * 規定時間内に連続クラッシュを検知した場合はペイロードのフックを自動抑止する。
 */
internal class RainCrashGuardStore(
    private val guardFile: File,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val maxCrashes: Int = DEFAULT_MAX_CRASHES,
) {
    /** 永続化される保護状態。 */
    data class GuardState(
        val moduleVersion: Int = 0,
        val hostVersion: Long = 0L,
        val fingerprint: String = "",
        val resetEpoch: Long = 0L,
        val crashCount: Int = 0,
        val windowStart: Long = 0L,
        val blocked: Boolean = false,
        val pending: Boolean = false,
        val lastPid: Int = -1,
        val lastAttemptTime: Long = 0L,
        val consumedExitTime: Long = 0L,
        val countedPid: Int = -1,
        val provisionalPid: Int = -1,
        val provisionalPrevCrashCount: Int = 0,
        val provisionalPrevWindowStart: Long = 0L,
        val provisionalPrevBlocked: Boolean = false,
    )

    private fun GuardState.clearProvisional(): GuardState =
        copy(
            provisionalPid = -1,
            provisionalPrevCrashCount = 0,
            provisionalPrevWindowStart = 0L,
            provisionalPrevBlocked = false,
        )

    /** handleLoadPackage 段階での初期判定結果。 */
    data class AttemptOutcome(
        val allowed: Boolean,
        val blocked: Boolean,
        val resetTriggered: Boolean,
        val previousPid: Int,
        val previousAttemptTime: Long,
    )

    /** Application.attach 段階での最終判定結果。 */
    data class AttachOutcome(
        val allowed: Boolean,
        val blocked: Boolean,
        val resetTriggered: Boolean,
        val unblocked: Boolean = false,
    )

    /** 前回プロセスの終了理由、終了時刻、終了時の重要度。 */
    data class PreviousExit(val reason: Int, val timestamp: Long, val importance: Int)

    /**
     * ペイロード読み込み時に前回の未到達中断を確認し、今回の起動試行を記録する。
     */
    @Synchronized
    fun beginAttempt(
        now: Long,
        pid: Int,
        moduleVersion: Int,
        fingerprint: String,
        hostVersion: Long = 0L,
        resetEpoch: Long = 0L,
    ): AttemptOutcome {
        var state = readState()
        val previousPid = state.lastPid
        val previousAttemptTime = state.lastAttemptTime
        var resetTriggered = false

        if (shouldAutoReset(state, moduleVersion, hostVersion, fingerprint, resetEpoch)) {
            state =
                GuardState(
                    moduleVersion = moduleVersion,
                    hostVersion = if (hostVersion > 0L) hostVersion else state.hostVersion,
                    fingerprint = fingerprint,
                    resetEpoch = if (resetEpoch > 0L) resetEpoch else state.resetEpoch,
                )
            resetTriggered = true
        } else if (state.blocked) {
            return AttemptOutcome(
                allowed = false,
                blocked = true,
                resetTriggered = false,
                previousPid = previousPid,
                previousAttemptTime = previousAttemptTime,
            )
        }

        // 終了理由を取得できるまでは暫定計上し、時間窓が切り替わっても元の状態に戻せるようにする。
        if (
            state.pending &&
                state.lastPid > 0 &&
                state.lastPid != pid &&
                state.countedPid != state.lastPid &&
                now >= state.lastAttemptTime &&
                now - state.lastAttemptTime < windowMs
        ) {
            state =
                recordCrash(state, crashTime = now, crashedPid = state.lastPid, exitTime = null)
                    .copy(
                        provisionalPid = state.lastPid,
                        provisionalPrevCrashCount = state.crashCount,
                        provisionalPrevWindowStart = state.windowStart,
                        provisionalPrevBlocked = state.blocked,
                    )
        } else {
            state = state.clearProvisional()
        }

        val next =
            state.copy(
                moduleVersion = moduleVersion,
                hostVersion = if (hostVersion > 0L) hostVersion else state.hostVersion,
                fingerprint = fingerprint,
                resetEpoch = if (resetEpoch > 0L) resetEpoch else state.resetEpoch,
                pending = !state.blocked,
                lastPid = if (state.blocked) state.lastPid else pid,
                lastAttemptTime = if (state.blocked) state.lastAttemptTime else now,
            )
        writeState(next)
        return AttemptOutcome(
            allowed = !next.blocked,
            blocked = next.blocked,
            resetTriggered = resetTriggered,
            previousPid = previousPid,
            previousAttemptTime = previousAttemptTime,
        )
    }

    /**
     * Application.attach 時点で取得できる Rain バージョン・ConfigProvider の resetEpoch・
     * ApplicationExitInfo を反映して最終的な許可状態を確定する。
     */
    @Synchronized
    fun reconcileAttached(
        now: Long,
        pid: Int,
        moduleVersion: Int,
        hostVersion: Long,
        fingerprint: String,
        resetEpoch: Long,
        previousPid: Int,
        previousAttemptTime: Long,
        exitReason: Int?,
        exitTimestamp: Long?,
        exitImportance: Int? = null,
    ): AttachOutcome {
        var state = readState()
        var changed = false
        var unblocked = false

        if (shouldAutoReset(state, moduleVersion, hostVersion, fingerprint, resetEpoch)) {
            state =
                GuardState(
                    moduleVersion = moduleVersion,
                    hostVersion = hostVersion,
                    fingerprint = fingerprint,
                    resetEpoch = if (resetEpoch > 0L) resetEpoch else state.resetEpoch,
                    pending = true,
                    lastPid = pid,
                    lastAttemptTime = now,
                )
            writeState(state)
            return AttachOutcome(allowed = true, blocked = false, resetTriggered = true)
        }

        if (hostVersion > 0L && state.hostVersion == 0L) {
            state = state.copy(hostVersion = hostVersion)
            changed = true
        }
        if (resetEpoch > 0L && state.resetEpoch == 0L) {
            state = state.copy(resetEpoch = resetEpoch)
            changed = true
        }

        // 暫定計上した PID の終了理由が判明したときだけ、取り消しまたは確定を行う。
        if (previousPid > 0 && previousPid == state.provisionalPid && exitReason != null) {
            if (isBenignExit(exitReason, exitImportance)) {
                unblocked = state.blocked && !state.provisionalPrevBlocked
                state =
                    state.copy(
                        crashCount = state.provisionalPrevCrashCount,
                        windowStart = state.provisionalPrevWindowStart,
                        blocked = state.provisionalPrevBlocked,
                        countedPid = if (state.countedPid == previousPid) -1 else state.countedPid,
                    )
                if (unblocked) {
                    // 暫定ブロックで記録を見送った今回の起動試行を補う。
                    state = state.copy(pending = true, lastPid = pid, lastAttemptTime = now)
                }
            }
            state = state.clearProvisional()
            if (exitTimestamp != null && exitTimestamp > state.consumedExitTime) {
                state = state.copy(consumedExitTime = exitTimestamp)
            }
            changed = true
        } else if (
            // 安定状態に達した後のクラッシュも、同じ終了を二重計上せずに反映する。
            !state.blocked &&
                isCrashExit(exitReason, exitImportance) &&
                exitTimestamp != null &&
                previousPid > 0 &&
                previousPid != pid &&
                previousPid != state.countedPid &&
                exitTimestamp > state.consumedExitTime &&
                previousAttemptTime > 0L &&
                exitTimestamp >= previousAttemptTime &&
                exitTimestamp - previousAttemptTime < windowMs
        ) {
            state =
                recordCrash(
                    state = state.clearProvisional(),
                    crashTime = exitTimestamp,
                    crashedPid = previousPid,
                    exitTime = exitTimestamp,
                )
            if (state.blocked) {
                state = state.copy(pending = false)
            }
            changed = true
        } else if (
            exitTimestamp != null &&
                previousPid > 0 &&
                previousPid == state.countedPid &&
                exitTimestamp > state.consumedExitTime
        ) {
            state = state.copy(consumedExitTime = exitTimestamp)
            changed = true
        }

        if (changed) {
            writeState(state)
        }
        return AttachOutcome(
            allowed = !state.blocked,
            blocked = state.blocked,
            resetTriggered = false,
            unblocked = unblocked,
        )
    }

    /**
     * 起動処理が安定状態へ到達したことを記録する。
     * 時間窓内のクラッシュ件数は維持し、healthy() 後のクラッシュでも ApplicationExitInfo 経由で検知可能にする。
     */
    @Synchronized
    fun markHealthy(pid: Int) {
        val state = readState()
        if (state.lastPid != pid || !state.pending) return
        writeState(state.copy(pending = false))
    }

    /** 現在の永続化状態を読み取る（テスト・診断用）。 */
    @Synchronized
    internal fun readState(): GuardState {
        if (!guardFile.isFile) return GuardState()
        return runCatching {
            val props = Properties()
            FileInputStream(guardFile).use { props.load(it) }
            GuardState(
                moduleVersion = props.getProperty("module_version")?.toIntOrNull() ?: 0,
                hostVersion = props.getProperty("host_version")?.toLongOrNull() ?: 0L,
                fingerprint = props.getProperty("fingerprint").orEmpty(),
                resetEpoch = props.getProperty("reset_epoch")?.toLongOrNull() ?: 0L,
                crashCount = props.getProperty("crash_count")?.toIntOrNull() ?: 0,
                windowStart = props.getProperty("window_start")?.toLongOrNull() ?: 0L,
                blocked = props.getProperty("blocked")?.toBoolean() ?: false,
                pending = props.getProperty("pending")?.toBoolean() ?: false,
                lastPid = props.getProperty("last_pid")?.toIntOrNull() ?: -1,
                lastAttemptTime = props.getProperty("last_attempt_time")?.toLongOrNull() ?: 0L,
                consumedExitTime = props.getProperty("consumed_exit_time")?.toLongOrNull() ?: 0L,
                countedPid = props.getProperty("counted_pid")?.toIntOrNull() ?: -1,
                provisionalPid = props.getProperty("provisional_pid")?.toIntOrNull() ?: -1,
                provisionalPrevCrashCount =
                    props.getProperty("provisional_prev_crash_count")?.toIntOrNull() ?: 0,
                provisionalPrevWindowStart =
                    props.getProperty("provisional_prev_window_start")?.toLongOrNull() ?: 0L,
                provisionalPrevBlocked =
                    props.getProperty("provisional_prev_blocked")?.toBoolean() ?: false,
            )
        }.getOrDefault(GuardState())
    }

    private fun shouldAutoReset(
        state: GuardState,
        moduleVersion: Int,
        hostVersion: Long,
        fingerprint: String,
        resetEpoch: Long,
    ): Boolean {
        val hasSavedVersion =
            state.moduleVersion != 0 || state.hostVersion != 0L || state.fingerprint.isNotEmpty()
        if (!hasSavedVersion) return false
        if (state.moduleVersion != 0 && state.moduleVersion != moduleVersion) return true
        if (state.hostVersion > 0L && hostVersion > 0L && state.hostVersion != hostVersion) return true
        if (fingerprint.isNotEmpty() && state.fingerprint.isNotEmpty() && state.fingerprint != fingerprint) {
            return true
        }
        if (resetEpoch > 0L && resetEpoch != state.resetEpoch) return true
        return false
    }

    private fun recordCrash(
        state: GuardState,
        crashTime: Long,
        crashedPid: Int,
        exitTime: Long?,
    ): GuardState {
        // 終了時刻が今回の起動時刻より前でも照合できるよう、両方の時刻を最初のクラッシュに合わせる。
        val current =
            CrashGuardState(
                moduleVersion = state.moduleVersion,
                scopeSignature = state.fingerprint,
                strikes = state.crashCount,
                disabled = state.blocked,
                resetEpoch = state.resetEpoch,
                lastAttemptAtMs = state.windowStart,
                windowStartAtMs = state.windowStart,
            )
        val (_, next) =
            CrashGuardPolicy.evaluateBegin(
                current = current,
                moduleVersion = current.moduleVersion,
                scopeSignature = current.scopeSignature,
                resetEpoch = current.resetEpoch,
                nowMs = crashTime,
                maxStrikes = maxCrashes,
                strikeWindowMs = windowMs,
            )
        val nextBlocked = state.blocked || next.disabled
        return state.copy(
            crashCount = next.strikes,
            windowStart = next.windowStartAtMs,
            blocked = nextBlocked,
            countedPid = crashedPid,
            consumedExitTime =
                if (exitTime != null) maxOf(state.consumedExitTime, exitTime)
                else state.consumedExitTime,
        )
    }

    private fun writeState(state: GuardState) {
        val parent = guardFile.parentFile ?: return
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) return
        val props =
            Properties().apply {
                setProperty("module_version", state.moduleVersion.toString())
                setProperty("host_version", state.hostVersion.toString())
                setProperty("fingerprint", state.fingerprint)
                setProperty("reset_epoch", state.resetEpoch.toString())
                setProperty("crash_count", state.crashCount.toString())
                setProperty("window_start", state.windowStart.toString())
                setProperty("blocked", state.blocked.toString())
                setProperty("pending", state.pending.toString())
                setProperty("last_pid", state.lastPid.toString())
                setProperty("last_attempt_time", state.lastAttemptTime.toString())
                setProperty("consumed_exit_time", state.consumedExitTime.toString())
                setProperty("counted_pid", state.countedPid.toString())
                setProperty("provisional_pid", state.provisionalPid.toString())
                setProperty("provisional_prev_crash_count", state.provisionalPrevCrashCount.toString())
                setProperty("provisional_prev_window_start", state.provisionalPrevWindowStart.toString())
                setProperty("provisional_prev_blocked", state.provisionalPrevBlocked.toString())
            }
        val tmp = File(parent, "${guardFile.name}.tmp")
        FileOutputStream(tmp).use { out ->
            props.store(out, "RainCompat CrashGuard")
            out.flush()
            out.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(),
                guardFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), guardFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 120_000L
        const val DEFAULT_MAX_CRASHES = CrashGuardPolicy.DEFAULT_MAX_STRIKES
        const val GUARD_SUBDIR = "raincompat"
        const val GUARD_FILE_NAME = "crash_guard.properties"
        private const val CONFIG_URI = "content://dev.ryuya.raincompat.config"
        private const val TAG = "RainCompat"

        /** ApplicationInfo から DE ストレージ配下の専用ガードファイルパスを解決する。 */
        fun guardFileFromAppInfo(appInfo: ApplicationInfo?): File? {
            val baseDir =
                appInfo?.deviceProtectedDataDir?.takeIf { it.isNotBlank() }
                    ?: appInfo?.dataDir?.takeIf { it.isNotBlank() }
                    ?: return null
            return File(File(File(baseDir, "files"), GUARD_SUBDIR), GUARD_FILE_NAME)
        }

        /** Context から DE ストレージ配下の専用ガードファイルパスを解決する。 */
        fun guardFileFromContext(context: Context): File {
            val deContext =
                runCatching { context.createDeviceProtectedStorageContext() }.getOrDefault(context)
            return File(File(deContext.filesDir, GUARD_SUBDIR), GUARD_FILE_NAME)
        }

        /** ConfigProvider から手動リセット世代 (reset_epoch) を不安定クライアント経由で読み取る。 */
        fun queryResetEpoch(context: Context): Long =
            runCatching {
                val uri = Uri.parse(CONFIG_URI)
                val client =
                    context.contentResolver.acquireUnstableContentProviderClient(uri)
                        ?: return@runCatching 0L
                try {
                    client.call("read", null, null)?.getLong("reset_epoch", 0L) ?: 0L
                } finally {
                    runCatching { client.close() }
                }
            }.getOrDefault(0L)

        /** 保護発動状態などを ConfigProvider へベストエフォートで報告する。 */
        fun reportState(context: Context, state: String) {
            runCatching {
                val uri = Uri.parse(CONFIG_URI)
                val client =
                    context.contentResolver.acquireUnstableContentProviderClient(uri) ?: return
                try {
                    val extras = Bundle().apply { putString("state", state) }
                    client.call("report", null, extras)
                } finally {
                    runCatching { client.close() }
                }
            }.onFailure { error ->
                Log.d(TAG, "ConfigProvider report unavailable: ${error.javaClass.simpleName}")
            }
        }

        private fun isBackground(importance: Int?): Boolean =
            importance != null && importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE

        internal fun isBenignExit(reason: Int?, importance: Int? = null): Boolean =
            when (reason) {
                ApplicationExitInfo.REASON_EXIT_SELF,
                ApplicationExitInfo.REASON_LOW_MEMORY,
                ApplicationExitInfo.REASON_USER_REQUESTED,
                ApplicationExitInfo.REASON_USER_STOPPED,
                ApplicationExitInfo.REASON_DEPENDENCY_DIED,
                ApplicationExitInfo.REASON_PERMISSION_CHANGE,
                ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
                ApplicationExitInfo.REASON_PACKAGE_UPDATED,
                ApplicationExitInfo.REASON_OTHER,
                ApplicationExitInfo.REASON_FREEZER,
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> true
                ApplicationExitInfo.REASON_ANR -> isBackground(importance)
                else -> false
            }

        internal fun isCrashExit(reason: Int?, importance: Int? = null): Boolean =
            when (reason) {
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> true
                // 重要度が不明な場合も起動中の応答停止を見逃さない。
                ApplicationExitInfo.REASON_ANR -> !isBackground(importance)
                else -> false
            }

        /** 前回 PID の直近の終了情報を ApplicationExitInfo から取得する。 */
        fun findPreviousExit(context: Context, previousPid: Int): PreviousExit? {
            if (previousPid <= 0 || previousPid == Process.myPid()) return null
            return runCatching {
                val am = context.getSystemService(ActivityManager::class.java) ?: return null
                val exit =
                    am.getHistoricalProcessExitReasons(context.packageName, previousPid, 4)
                        .firstOrNull { it.pid == previousPid }
                        ?: return null
                PreviousExit(exit.reason, exit.timestamp, exit.importance)
            }.getOrNull()
        }

        /** 現在のホストアプリのバージョンコードを取得する。 */
        fun hostVersionCode(context: Context): Long =
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
            }.getOrDefault(0L)

        /** 現在の OS ビルド指紋を返す。 */
        fun currentFingerprint(): String = Build.FINGERPRINT.orEmpty()
    }
}

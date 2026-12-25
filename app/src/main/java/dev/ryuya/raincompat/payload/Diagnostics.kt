package dev.ryuya.raincompat.payload

import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Process
import android.os.UserManager
import android.util.Log
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** 診断と安定確認の書き込み順を保ち、待機中はワーカーを終了する。 */
internal val payloadWorker =
    ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread(task, "RainCompatEvents").apply { isDaemon = true }
    }

/** ユーザー解除後にだけ CE に記録する。ファイル操作と状態報告は全て直列化する。 */
internal object Diagnostics {
    private var folder: File? = null

    fun attach(context: Context, history: Lazy<List<ApplicationExitInfo>>) {
        val attachedAt = System.currentTimeMillis()
        submit {
            if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return@submit
            if (context.isDeviceProtectedStorage) return@submit
            val directory = File(context.filesDir, "raincompat")
            check(directory.isDirectory || directory.mkdirs())
            folder = directory
            record("application_attached", attachedAt)
            val marker = File(directory, "last-exit-time")
            val since = if (marker.exists()) marker.readText().toLongOrNull() ?: 0L else 0L
            var newest = since
            for (exit in history.value.asReversed()) {
                if (exit.timestamp <= since) continue
                write(
                    JSONObject()
                        .put("event", "previous_exit")
                        .put("time", exit.timestamp)
                        .put("reason", exit.reason)
                        .put("status", exit.status)
                        .put("pid", exit.pid),
                )
                newest = maxOf(newest, exit.timestamp)
            }
            if (newest > since) marker.writeText(newest.toString())
        }
    }

    fun report(context: Context, state: String) {
        submit { RainCrashGuardStore.reportState(context, state) }
    }

    fun event(name: String) {
        val time = System.currentTimeMillis()
        submit { record(name, time) }
    }

    private fun submit(action: () -> Unit) {
        payloadWorker.execute {
            runCatching(action).onFailure {
                Log.w("RainCompat", "Diagnostic storage unavailable: ${it.javaClass.simpleName}")
            }
        }
    }

    private fun record(name: String, time: Long) {
        if (folder == null) return
        write(JSONObject().put("event", name).put("time", time).put("pid", Process.myPid()))
    }

    private fun write(event: JSONObject) {
        val directory = folder ?: return
        val current = File(directory, "diagnostics.jsonl")
        if (current.length() >= 32768) {
            val previous = File(directory, "diagnostics.previous.jsonl")
            if (previous.exists()) check(previous.delete())
            check(current.renameTo(previous))
        }
        current.appendText(event.toString() + "\n")
    }
}

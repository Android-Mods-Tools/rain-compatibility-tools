package dev.ryuya.raincompat

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/** Rain の UID からだけ設定の参照と所定の状態の報告を受け付ける。 */
class ConfigProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val app = requireNotNull(context)
        // ADB 経由で実施済みの置換を記録する専用経路。コマンドの実行や Rain の読み出しは行わない。
        if (method == "record_install") {
            if (Binder.getCallingUid() != 0) throw SecurityException("Root required")
            val sha = requireNotNull(extras?.getString("sha"))
            require(sha.matches(Regex("[0-9a-f]{64}")))
            val enabled = extras.getBoolean("enabled", false)
            synchronized(CacheInstaller.operationLock) {
                CacheJournal(app.getSharedPreferences("settings", 0)).recordExternalInstall(sha, enabled)
            }
            return Bundle()
        }
        val packages = app.packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        if ("dev.raincord.app" !in packages) throw SecurityException("Rain required")
        val prefs = app.getSharedPreferences("settings", 0)
        return when (method) {
            "read" ->
                synchronized(prefs) {
                    Bundle().apply {
                        putBoolean("enabled", prefs.getBoolean("enabled", true))
                        putLong("reset_epoch", prefs.getLong("reset_epoch", 0L))
                    }
                }
            "report" -> {
                val state = extras?.getString("state")
                require(
                    state in
                        setOf(
                            "ready",
                            "disabled",
                            "blocked",
                            "unsupported",
                            "setup_failed",
                            "repaired",
                            "retry_failed",
                        ),
                )
                synchronized(prefs) {
                    // 復元後も動作している旧プロセスの通知でオフ表示を上書きしない。
                    if (!prefs.getBoolean("enabled", true)) return Bundle()
                    val edit = prefs.edit().putString("state", state)
                        .putLong("updated", System.currentTimeMillis())
                    if (state == "repaired") edit.putInt("repairs", prefs.getInt("repairs", 0) + 1)
                    if (state == "retry_failed") edit.putInt("failed", prefs.getInt("failed", 0) + 1)
                    edit.apply()
                }
                Bundle()
            }
            else -> throw IllegalArgumentException("Unknown operation")
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException()

    companion object {
        val URI: Uri = Uri.parse("content://dev.ryuya.raincompat.config")
    }
}

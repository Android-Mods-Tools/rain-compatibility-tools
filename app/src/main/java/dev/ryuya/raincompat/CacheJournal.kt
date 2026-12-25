package dev.ryuya.raincompat

import android.content.SharedPreferences

/** 置換前に保存する計画。復旧時には同じモジュール、同じパス、同じ置換元かを検証する。 */
internal data class CacheReplacement(
    val path: String,
    val original: String,
    val previous: String,
    val expected: String,
    val enabled: Boolean,
    val version: Int,
)

internal class CacheJournal(private val settings: SharedPreferences) {
    fun recordExternalInstall(sha: String, enabled: Boolean) {
        settings.commitChecked {
            clearPending()
            remove("cache_path")
            remove("applied_version")
            putString("installed_sha", sha)
            putBoolean("enabled", enabled)
            putString("state", if (enabled) "waiting" else "disabled")
        }
    }

    private fun pending(): CacheReplacement? {
        val expected = settings.getString("pending_sha", null) ?: return null
        if (!settings.contains("pending_enabled")) return null
        return CacheReplacement(
            settings.getString("pending_path", null) ?: return null,
            settings.getString("pending_original_sha", null) ?: return null,
            settings.getString("pending_previous_sha", null) ?: return null,
            expected,
            settings.getBoolean("pending_enabled", false),
            settings.getInt("pending_version", 0),
        ).takeIf { it.version > 0 && it.expected.matches(Regex("[a-f0-9]{64}")) }
    }

    fun reconcile(path: String, original: String, actual: String) {
        val installed = settings.getString("installed_sha", null)
        val installedPath = settings.getString("cache_path", null)
        fun known(hash: String) =
            hash == original || (hash == installed && (installedPath == null || installedPath == path))

        val plan = pending()
        if (
            plan != null && plan.path == path && plan.original == original &&
                known(plan.previous) && actual == plan.expected
        ) {
            promote(plan)
            return
        }
        check(known(actual)) { "Unknown cache contents; left unchanged" }
        // 置換前の中断、または Rain が再展開した既知のキャッシュだけを破棄対象とする。
        if (settings.contains("pending_sha")) settings.commitChecked { clearPending() }
    }

    fun replace(plan: CacheReplacement, replaceAndReadHash: () -> String) {
        settings.commitChecked {
            putString("pending_sha", plan.expected)
            putString("pending_path", plan.path)
            putString("pending_original_sha", plan.original)
            putString("pending_previous_sha", plan.previous)
            putBoolean("pending_enabled", plan.enabled)
            putInt("pending_version", plan.version)
        }
        check(replaceAndReadHash() == plan.expected) { "Installed cache verification failed" }
        promote(plan)
    }

    private fun promote(plan: CacheReplacement) {
        settings.commitChecked {
            putBoolean("enabled", plan.enabled)
            putString("installed_sha", plan.expected)
            putString("original_sha", plan.original)
            putString("cache_path", plan.path)
            putInt("applied_version", plan.version)
            putString("state", if (plan.enabled) "waiting" else "disabled")
            clearPending()
        }
    }

    private fun SharedPreferences.Editor.clearPending() {
        remove("pending_sha")
        remove("pending_path")
        remove("pending_original_sha")
        remove("pending_previous_sha")
        remove("pending_enabled")
        remove("pending_version")
    }
}

/** commit 失敗時もメモリ上には編集が反映されるため、同一プロセスでの再試行前に差分を戻す。 */
internal fun SharedPreferences.commitChecked(update: SharedPreferences.Editor.() -> Unit) {
    synchronized(this) {
        val before = all
        if (edit().apply(update).commit()) return
        val after = all
        val rollback = edit()
        for (key in before.keys + after.keys) {
            if (before[key] == after[key]) continue
            when (val old = before[key]) {
                null -> rollback.remove(key)
                is String -> rollback.putString(key, old)
                is Long -> rollback.putLong(key, old)
                is Int -> rollback.putInt(key, old)
                is Boolean -> rollback.putBoolean(key, old)
            }
        }
        check(rollback.commit()) { "Settings write and rollback failed" }
        error("Settings write failed")
    }
}

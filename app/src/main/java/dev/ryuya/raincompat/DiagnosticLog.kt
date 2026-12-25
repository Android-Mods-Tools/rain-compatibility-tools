package dev.ryuya.raincompat

import android.content.Context
import java.text.DateFormat
import java.util.Date
import org.json.JSONObject

/** 書き込み途中の行や破損した行があっても、他の記録は残す。 */
internal fun parseDiagnostics(raw: String, label: (String, JSONObject) -> String): List<String> {
    val format = DateFormat.getDateTimeInstance()
    return raw.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
        runCatching {
            val entry = JSONObject(line)
            val time = format.format(Date(entry.getLong("time")))
            "$time\n${label(entry.getString("event"), entry)}"
        }.getOrNull()
    }.toList()
}

internal fun formatDiagnostics(app: Context, raw: String): String =
    parseDiagnostics(raw) { name, entry ->
        if (name == "previous_exit") {
            app.getString(R.string.event_exit, entry.optInt("reason"), entry.optInt("status"))
        } else {
            app.getString(
                when (name) {
                    "application_attached" -> R.string.event_attached
                    "activity_creation_started" -> R.string.event_activity_start
                    "activity_context_created" -> R.string.event_activity_ready
                    "activity_creation_threw" -> R.string.event_activity_failed
                    "repaired" -> R.string.status_repaired
                    "retry_failed" -> R.string.status_retry_failed
                    "retry_threw" -> R.string.event_retry_threw
                    "retry_internal_error" -> R.string.event_retry_internal_error
                    "bg_memory_trimmed" -> R.string.event_bg_memory_trimmed
                    "bg_memory_trim_partial" -> R.string.event_bg_memory_trim_partial
                    "bg_memory_trim_unsupported" -> R.string.event_bg_memory_trim_unsupported
                    "bg_memory_trim_failed" -> R.string.event_bg_memory_trim_failed
                    "crash_guard_blocked" -> R.string.event_crash_guard_blocked
                    "crash_guard_reset" -> R.string.event_crash_guard_reset
                    "unsupported" -> R.string.status_unsupported
                    "setup_failed" -> R.string.status_setup_failed
                    else -> R.string.event_unknown
                },
            )
        }
    }.joinToString("\n\n")

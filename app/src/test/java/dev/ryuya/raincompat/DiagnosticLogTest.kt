package dev.ryuya.raincompat

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticLogTest {
    @Test
    fun malformedOrIncompleteLinesDoNotHideValidEvents() {
        val raw = """
            {"time":1,"event":"application_attached"}
            {"event":"broken"
            {"time":2}
            {"time":"bad","event":"repaired"}

            {"time":3,"event":"previous_exit","reason":17}
        """.trimIndent()
        val entries = parseDiagnostics(raw) { name, entry -> "$name:${entry.optInt("reason")}" }
        assertEquals(
            listOf("application_attached:0", "previous_exit:17"),
            entries.map { it.substringAfterLast('\n') },
        )
    }
}

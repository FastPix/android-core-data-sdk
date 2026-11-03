package io.fastpix.data.domain.registry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * PARAMETERS.md is generated from the registry, so the documented parameter list cannot drift from
 * the code. To regenerate after a registry change, run the unit tests with UPDATE_PARAMETER_TABLES=1.
 */
class ParameterTablesTest {

    private val file = File("PARAMETERS.md")

    @Test
    fun `PARAMETERS md matches the registry`() {
        val expected = render()
        if (System.getenv("UPDATE_PARAMETER_TABLES") == "1") file.writeText(expected)
        assertTrue("PARAMETERS.md is missing; run with UPDATE_PARAMETER_TABLES=1", file.exists())
        assertEquals("PARAMETERS.md is out of date; run with UPDATE_PARAMETER_TABLES=1", expected, file.readText())
    }

    private fun render(): String = buildString {
        appendLine("# Parameters")
        appendLine()
        appendLine("Generated from `FastPixParameterKey` by `ParameterTablesTest`. Do not edit by hand.")
        appendLine()
        val counts = FastPixParameterKey.entries.groupingBy { it.availability }.eachCount()
        appendLine(
            "${FastPixParameterKey.entries.size} parameters: " +
                    Availability.entries.joinToString(", ") { "${counts[it] ?: 0} ${it.name.lowercase()}" } + "."
        )
        appendLine()
        appendLine("| Parameter | Wire key | Type | Source | Events | Stripped on viewCompleted | Omission | Android | Minimum platform |")
        appendLine("|---|---|---|---|---|---|---|---|---|")
        FastPixParameterKey.entries.forEach { key ->
            val events = when (key.eventPolicy) {
                EventPolicy.CHANGE_TRACKED -> "viewBegin, then on change"
                EventPolicy.REQUEST_EVENTS -> "request events, in full"
                EventPolicy.AD_STATE -> "viewBegin, then on change; viewCompleted"
                else -> key.events.sorted().joinToString(", ")
            }
            appendLine(
                "| `${key.canonicalName}` | `${key.wireKey}` | ${key.valueType.name.lowercase()} | " +
                        "${key.provenance.name.lowercase()} | $events | " +
                        "${if (key.stripOnCompleted) "yes" else "no"} | ${key.omission.name.lowercase()} | " +
                        "${key.availability.name.lowercase()} | ${key.minimumPlatform ?: "—"} |"
            )
        }
    }
}

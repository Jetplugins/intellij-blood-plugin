package dev.jetplugins.blood

import com.google.gson.JsonObject

internal fun checkSummary(data: JsonObject) = buildString {
    for (key in
        listOf("defs", "rechecked", "rebuilds", "peak_rss_bytes", "generation", "seal_hit")) if (
        data.has(key)
    )
        appendLine(key.replace('_', ' ') + "    " + data.field(key))
    data
        .get("work")
        ?.takeIf { it.isJsonObject }
        ?.asJsonObject
        ?.entrySet()
        ?.filter { it.value.toString() != "0" }
        ?.forEach { appendLine(it.key.replace('_', ' ') + "    " + it.value) }
}

internal fun BloodContext.impact() {
    estimateImpact { compilerImpact() }
}

private fun BloodContext.compilerImpact() {
    json("check", failed = true) { d ->
        val errors = d.get("diagnostics")?.asJsonArray?.joinToString("\n") { it.asString }.orEmpty()
        if (
            details(
                "Incremental Compilation",
                checkSummary(d) + "\n" + errors,
                if (errors.isBlank()) "Run Tests" else "Close",
            ) && errors.isBlank()
        ) {
            json("test", failed = true) { report ->
                val tests = report.rows("choices")
                val rows = tests.groupBy { it.field("cached") == "true" }
                show(
                    "Test impact.txt",
                    "Executed or uncached    ${rows[false].orEmpty().size}\nReused    ${rows[true].orEmpty().size}\n\n" +
                        tests.joinToString("\n") { t ->
                            (if (t.field("cached") == "true") "Cached"
                            else
                                t.get("observation")
                                    ?.takeIf { it.isJsonObject }
                                    ?.asJsonObject
                                    ?.field("stop") ?: "No result") +
                                "    " +
                                t.field("name") +
                                "    " +
                                t.field("reason")
                        } +
                        if (tests.isEmpty()) report.toString() else "",
                )
            }
        }
    }
}

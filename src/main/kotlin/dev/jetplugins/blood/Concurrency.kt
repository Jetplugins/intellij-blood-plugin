package dev.jetplugins.blood

import com.google.gson.JsonObject

internal fun scheduleEvents(report: JsonObject) =
    report.rows("choices").flatMap { test ->
        test
            .get("observation")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?.rows("history")
            .orEmpty()
            .map { event ->
                val kind = event.get("kind").toString()
                val group =
                    when {
                        "ancel" in kind -> "Cancellation"
                        "ork" in kind || "pawn" in kind -> "Spawn"
                        "oin" in kind -> "Join"
                        else -> "VM"
                    }
                event.field("step") +
                    "    " +
                    group +
                    "    " +
                    event.field("symbol") +
                    "    " +
                    kind
            }
    }

internal fun BloodContext.concurrency() {
    val target =
        ask("Exact VM test name or replay token", word)?.takeIf {
            it.isNotBlank() && !it.startsWith("-")
        } ?: return
    val args = if (target.startsWith("bt1_")) listOf("--replay", target) else listOf(target)
    json("test", "--engine", "vm", "--trace", *args.toTypedArray(), failed = true) { report ->
        val events = scheduleEvents(report)
        if (events.isEmpty()) show("VM trace.txt", report.toString())
        else
            timeline(
                "VM Trace · " + target.take(60),
                events,
                "Recorded VM events only · switches and cancellations appear when reported",
            )
    }
}

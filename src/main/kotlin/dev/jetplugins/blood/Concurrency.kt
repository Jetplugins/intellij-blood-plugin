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
    editor
        ?.selectionModel
        ?.selectedText
        ?.trim()
        ?.takeIf { it.startsWith("{") }
        ?.let {
            showTrace(com.google.gson.JsonParser.parseString(it).asJsonObject, "Selected VM trace")
            return
        }
    val sel = editor?.selectionModel
    val scope = sel?.selectedText?.let(::taskScope)
    if (scope != null && file != null) {
        val (mode, tasks) = scope
        val rule =
            when (mode) {
                "all" -> "All tasks must succeed. A failure cancels the remaining tasks."
                "race" -> "First result wins, including an error. Other tasks are cancelled."
                "race_ok" -> "First success wins. Failures leave other tasks running."
                else -> "The scope waits for all tasks and cancellation cleanup."
            }
        val rows = tasks.mapIndexed { i, (at, task) ->
            val line = editor.document.getLineNumber(sel.selectionStart + at) + 1
            InsightRow(
                "Task " + (i + 1),
                line.toString(),
                task,
                task,
                BloodLocation(file.path, line, 1, mode),
            )
        }
        explore("Concurrent tasks · " + mode, "Source plan · " + rule, rows)
        return
    }
    val target =
        ask("Exact VM test name or replay token", word)?.takeIf {
            it.isNotBlank() && !it.startsWith("-")
        } ?: return
    val args = if (target.startsWith("bt1_")) listOf("--replay", target) else listOf(target)
    json("test", "--engine", "vm", "--trace", *args.toTypedArray(), failed = true) { report ->
        showTrace(report, target)
    }
}

internal fun taskScope(source: String): Pair<String, List<Pair<Int, String>>>? {
    val code = uiCode(source)
    val m =
        Regex("""^\s*(all|race_ok|race|scope)\s*(?:\([^)]*\))?\s*\{""").find(code) ?: return null
    val mode = m.groupValues[1]
    val tasks = mutableListOf<Pair<Int, String>>()
    var depth = 0
    var start = m.range.last + 1
    for (i in start until code.length) {
        val c = code[i]
        if (depth == 0 && (c == '}' || c == ',' || c == '\n')) {
            val stmt = source.substring(start, i).trim()
            if (stmt.isNotEmpty() && (mode != "scope" || "fork" in code.substring(start, i)))
                tasks += start to stmt
            if (c == '}') return mode to tasks
            start = i + 1
        } else if (c in "([{") depth++ else if (c in ")]}") depth--
    }
    return null
}

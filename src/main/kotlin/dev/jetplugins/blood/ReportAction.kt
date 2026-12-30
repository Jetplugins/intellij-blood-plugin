package dev.jetplugins.blood

import com.google.gson.*
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAwareAction

internal fun readReports(input: String): List<JsonObject> {
    val trimmed = input.trim()
    return try {
        listOf(JsonParser.parseString(trimmed).asJsonObject)
    } catch (_: JsonSyntaxException) {
        val lines = trimmed.lineSequence().filter { it.isNotBlank() }.take(3).toList()
        require(lines.size == 2) { "Select one report or two JSON Lines benchmark records." }
        lines.map { JsonParser.parseString(it).asJsonObject }
    }
}

class ReportAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val ed = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible =
            e.project != null &&
                ed != null &&
                ed.selectionModel.hasSelection() &&
                ed.selectionModel.selectionEnd - ed.selectionModel.selectionStart <= 2_000_000 &&
                e.getData(CommonDataKeys.VIRTUAL_FILE)?.extension in
                    setOf("json", "jsonl", "txt", "log")
    }

    override fun actionPerformed(e: AnActionEvent) {
        val owner = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val data = editor.selectionModel.selectedText ?: return
        val ctx = BloodContext(owner, editor, e.getData(CommonDataKeys.VIRTUAL_FILE))
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { readReports(data) }
            ApplicationManager.getApplication().invokeLater {
                if (!owner.isDisposed)
                    ctx.safe {
                        val reports = result.getOrThrow()
                        val last = reports.last()
                        if (last.has("choices")) ctx.showTrace(last, "Selected VM trace")
                        else
                            ctx.benchmarkTable(
                                timingData(last),
                                if (reports.size == 2) timingData(reports.first()) else null,
                                if (reports.size == 2) "Compared with first record"
                                else "Selected report",
                            )
                    }
            }
        }
    }
}

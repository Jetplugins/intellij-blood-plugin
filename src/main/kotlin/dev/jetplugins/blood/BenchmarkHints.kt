package dev.jetplugins.blood

import com.google.gson.*
import com.intellij.codeInsight.hints.*
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.util.Key
import com.intellij.psi.*
import com.intellij.ui.components.JBLabel

internal val lastComparison = Key.create<Pair<String, Map<String, String>>>("blood.last.benchmark")

internal fun timingData(report: JsonObject): JsonObject {
    report
        .get("baseline")
        ?.takeIf { it.isJsonObject }
        ?.let {
            return it.asJsonObject
        }
    if (report.has("rows")) return report
    require(report.has("benchmarks")) { report.toString().take(1500) }
    val rows = JsonArray()
    for (entry in report.rows("benchmarks")) {
        val stats = entry.getAsJsonObject("stats") ?: continue
        val row = JsonObject()
        row.addProperty("name", entry.field("name"))
        for (field in listOf("median_ns", "p95_ns", "allocs", "buffer_copies")) row.add(
            field,
            stats.get(field + "_per_iter"),
        )
        rows.add(row)
    }
    return JsonObject().apply { add("rows", rows) }
}

internal fun timingHint(row: Array<String>): String? {
    val delta = row[3].removeSuffix("%").toDoubleOrNull() ?: return null
    val label =
        when {
            delta > 0 -> row[3] + " slower"
            delta < 0 -> row[3].removePrefix("-") + " faster"
            else -> "unchanged"
        }
    return row[2] + " ns · " + label + " vs baseline"
}

class BenchmarkHints : InlayHintsProvider<NoSettings> {
    override val name = "Blood benchmark comparisons"
    override val key = SettingsKey<NoSettings>("blood.benchmarks")
    override val group = InlayGroup.OTHER_GROUP
    override val previewText: String? = null

    override fun createSettings() = NoSettings()

    override fun createConfigurable(settings: NoSettings) =
        object : ImmediateConfigurable {
            override fun createComponent(listener: ChangeListener) =
                JBLabel("Show the last comparison next to benchmark declarations.")
        }

    override fun getCollectorFor(
        file: PsiFile,
        editor: Editor,
        settings: NoSettings,
        sink: InlayHintsSink,
    ): InlayHintsCollector? {
        val (pkg, hints) = file.project.getUserData(lastComparison) ?: return null
        if (hints.isEmpty() || file.virtualFile?.manifest()?.parent?.path != pkg) return null
        return object : FactoryInlayHintsCollector(editor) {
            override fun collect(
                element: PsiElement,
                editor: Editor,
                sink: InlayHintsSink,
            ): Boolean {
                if (element is NameNode && element.kind == "fn") {
                    val name =
                        listOf(file.ns(element.textOffset), element.text)
                            .filter { it.isNotEmpty() }
                            .joinToString(".")
                    val hint = hints[name] ?: return true
                    sink.addInlineElement(
                        element.textRange.endOffset,
                        true,
                        factory.smallText("  " + hint),
                        false,
                    )
                }
                return true
            }
        }
    }
}

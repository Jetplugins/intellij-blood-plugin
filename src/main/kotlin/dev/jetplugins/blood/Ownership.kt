package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.psi.*

internal fun BloodContext.sourceFile(): PsiFile {
    val doc = requireNotNull(editor?.document) { "Open a Blood source file." }
    val manager = PsiDocumentManager.getInstance(project)
    manager.commitDocument(doc)
    return requireNotNull(manager.getPsiFile(doc)?.takeIf { it is BloodFile }) {
        "Select Blood source."
    }
}

internal fun BloodContext.edit(
    title: String,
    range: IntRange,
    value: String,
    verify: Boolean = false,
) {
    review(
        title,
        mapOf(sourceFile() to listOf(Edit(TextRange(range.first, range.last + 1), value, verify))),
    )
}

internal data class BloodLocation(
    val path: String,
    val line: Int,
    val column: Int,
    val reason: String,
) {
    override fun toString() = "$path  ·  $line, $column    $reason"
}

internal fun conflictLocations(detail: String): List<BloodLocation> {
    // The compiler may include "(borrowed at expr 5)" before the actual file location.
    val reason =
        detail
            .lineSequence()
            .first()
            .substringBefore(" (borrowed at expr ")
            .substringBefore(" at ")
            .take(165)
    return Regex("""\bat (?!expr \d+\))(.+?\.blood):(\d+):(\d+)(?: \(expr \d+\))?(?:: ([^\n]+))?""")
        .findAll(detail)
        .map {
            val (p, l, c, label) = it.destructured
            BloodLocation(p, l.toInt(), c.toInt(), label.ifBlank { reason })
        }
        .toList()
}

internal fun BloodContext.ownership() {
    val modes =
        listOf(
            "Navigate compiler conflicts",
            "Show uses and ownership transfers",
            "Clone selected value",
        )
    choose("Ownership", modes) { mode ->
        when (modes.indexOf(mode)) {
            0 ->
                json("check", failed = true) { r ->
                    val messages = r.get("diagnostics")?.asJsonArray?.map { it.asString }.orEmpty()
                    val conflicts = messages.filter {
                        it.contains("[access]") || it.contains("borrow") || it.contains("move ")
                    }
                    val places = conflicts.flatMap(::conflictLocations)
                    if (places.isEmpty())
                        details(
                            "Ownership",
                            messages.joinToString("\n").ifBlank {
                                "No ownership conflicts reported."
                            },
                        )
                    else
                        explore(
                            "Ownership conflicts",
                            "Compiler findings · Select a reported location to open the source.",
                            places.map {
                                InsightRow(
                                    "Compiler",
                                    it.line.toString(),
                                    it.reason,
                                    it.toString(),
                                    it,
                                )
                            },
                        )
                }
            1 -> borrowTimeline()
            else -> {
                val sel = editor!!.selectionModel
                val id =
                    sel.selectedText?.takeIf { it.matches(Regex("""\w+(\.\w+)*""")) }
                        ?: error("Select an identifier or a field expression.")
                edit("Clone value", sel.selectionStart until sel.selectionEnd, "$id.clone()", true)
            }
        }
    }
}

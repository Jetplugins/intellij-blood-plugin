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
    val reason = detail.lineSequence().first().substringBefore(" at ").take(165)
    return Regex("""\bat (.+?\.blood):(\d+):(\d+)(?: \(expr \d+\))?(?:: ([^\n]+))?""")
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
                        choose("Move and borrow locations", places) {
                            goto(it.path, it.line, it.column)
                        }
                }
            1 -> {
                val psi = sourceFile()
                val target = psi.findElementAt(offset)?.target() ?: error("Select a binding.")
                val doc = editor!!.document
                val uses = psi.names().filter { it == target || it.target() == target }
                val locations = uses.map { n ->
                    val line = doc.getLineNumber(n.textOffset)
                    val start = doc.getLineStartOffset(line)
                    val kind =
                        if (n == target) "Declaration"
                        else
                            when (n.prevCode()?.text) {
                                "move" -> "Move"
                                "mut" -> "Mutable access"
                                else -> "Use"
                            }
                    BloodLocation(
                        psi.virtualFile.path,
                        line + 1,
                        n.textOffset - start + 1,
                        kind + "    " + text.substring(start, doc.getLineEndOffset(line)).trim(),
                    )
                }
                choose("Uses of " + target.text, locations) { goto(it.path, it.line, it.column) }
            }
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

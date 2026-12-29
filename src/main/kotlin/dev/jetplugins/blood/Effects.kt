package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

internal val effectClause = Regex("""\b(needs|fails)\s*\{([^{}]*)}""")

internal fun effectHeader(fn: NameNode): String {
    val body = fn.body() ?: error("Function body missing")
    return fn.containingFile.text.substring(fn.textOffset, body.textOffset)
}

internal fun changeEffect(
    header: String,
    kind: String,
    types: List<String>,
    remove: Boolean,
): String {
    require(types.all { it.matches(Regex("""[A-Za-z_]\w*(?:\.\w+)*""")) }) {
        "Enter comma-separated qualified types."
    }
    val clause = effectClause.findAll(uiCode(header)).firstOrNull { it.groupValues[1] == kind }
    if (clause != null) {
        val raw = header.substring(clause.range)
        require(
            raw == clause.value &&
                raw.substringAfter('{').substringBefore('}').matches(Regex("""[\w.,\s]*"""))
        ) {
            "Edit complex clauses manually."
        }
        val old = clause.groupValues[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val updated = if (remove) old - types.toSet() else (old + types).distinct()
        return header.replaceRange(
            clause.range,
            if (updated.isEmpty()) "" else "$kind { " + updated.joinToString() + " }",
        )
    }
    if (remove) return header
    val before =
        Regex(
                if (kind == "needs") """\b(fails|requires|ensures)\b"""
                else """\b(requires|ensures)\b"""
            )
            .find(uiCode(header))
            ?.range
            ?.first ?: header.length
    return header.replaceRange(
        before,
        before,
        (if (header.getOrNull(before - 1)?.isWhitespace() == true) "" else " ") +
            "$kind { " +
            types.joinToString() +
            " } ",
    )
}

internal fun BloodContext.effects() {
    val psi = sourceFile()
    val at = psi.findElementAt(offset) ?: error("Place the caret on a function.")
    val fn =
        at.target()?.takeIf { it.kind == "fn" }
            ?: CallGraph.owner(at)
            ?: error("Select a function.")
    val options =
        listOf(
            "Show effect hierarchy",
            "Add needs",
            "Add fails",
            "Remove needs",
            "Remove fails",
            "Propagate needs to callers",
            "Propagate fails to callers",
            "Provide test services",
            "Handle selected fallible expression",
        )
    choose("Effects · " + fn.text, options) { choice ->
        val index = options.indexOf(choice)
        when (index) {
            0 -> {
                val seen = mutableSetOf<NameNode>()
                val report = StringBuilder()
                fun visit(n: NameNode, depth: Int) {
                    if (depth > 16 || seen.size >= 150 || n.body() == null) return
                    val clauses =
                        effectClause.findAll(effectHeader(n)).joinToString(" ") { it.value }
                    report.appendLine("    ".repeat(depth) + CallGraph.label(n) + "    " + clauses)
                    if (seen.add(n)) CallGraph.callees(n).forEach { visit(it, depth + 1) }
                }
                visit(fn, 0)
                show("Effects of " + fn.text + ".txt", report.toString())
            }
            7,
            8 -> {
                val sel = editor!!.selectionModel
                val value = sel.selectedText ?: error("Select the expression or block to wrap.")
                val replacement =
                    if (index == 7)
                        "provide { std.sys.MemFs, std.sys.Clock.Fixed } {\n    $value\n}"
                    else "try " + value.removeSuffix("?")
                edit(choice, sel.selectionStart until sel.selectionEnd, replacement, true)
            }
            else -> {
                val kind = if ("needs" in choice) "needs" else "fails"
                val initial =
                    effectClause
                        .findAll(effectHeader(fn))
                        .firstOrNull { it.groupValues[1] == kind }
                        ?.groupValues
                        ?.get(2)
                        ?.trim()
                        .orEmpty()
                val names =
                    ask("Types for $kind", if (index > 2) initial else "")?.split(',')?.map {
                        it.trim()
                    } ?: return@choose
                val changes = mutableMapOf<PsiFile, MutableList<Edit>>()
                val seen = mutableSetOf<NameNode>()
                fun visit(n: NameNode) {
                    if (!seen.add(n)) return
                    require(seen.size <= 80) { "Select a narrower call graph." }
                    val old = effectHeader(n)
                    val after = changeEffect(old, kind, names, index == 3 || index == 4)
                    if (after != old)
                        changes
                            .getOrPut(n.containingFile) { mutableListOf() }
                            .add(Edit(TextRange.from(n.textOffset, old.length), after, true))
                    if (index == 5 || index == 6)
                        CallGraph.callers(n)
                            .filter {
                                it.containingFile.virtualFile.manifest() ==
                                    psi.virtualFile.manifest()
                            }
                            .forEach(::visit)
                }
                visit(fn)
                if (changes.isEmpty()) details("Effects", "No changes needed.")
                else review(choice, changes)
            }
        }
    }
}

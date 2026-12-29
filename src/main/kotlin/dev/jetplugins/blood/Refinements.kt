package dev.jetplugins.blood

import com.intellij.codeInsight.hints.*

internal fun constraints(source: String) =
    Regex("""(?m)\btype\s+(\w+)\s*=\s*([\w.]+)\s+where\s+([^\n;]+)""")
        .findAll(uiCode(source))
        .associate { m ->
            m.groupValues[1] to source.substring(m.groups[3]!!.range).trim()
        }

internal fun BloodContext.refinements() {
    val available = constraints(text)
    choose("Refinement types · current file", available.map { it.key + "    " + it.value }) { row ->
        val type = row.substringBefore(' ')
        val sel = editor!!.selectionModel
        if (sel.hasSelection())
            edit(
                "Check $type",
                sel.selectionStart until sel.selectionEnd,
                type + ".check(" + sel.selectedText + ")",
                true,
            )
        else {
            val def = Regex("""\btype\s+$type\b""").find(uiCode(text)) ?: return@choose
            editor.caretModel.moveToOffset(def.range.first)
            editor.scrollingModel.scrollToCaret(com.intellij.openapi.editor.ScrollType.CENTER)
        }
    }
}

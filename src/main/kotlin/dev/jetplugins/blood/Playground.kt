package dev.jetplugins.blood

import com.intellij.openapi.editor.*
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.util.Key
import com.intellij.ui.JBColor
import java.awt.*
import java.nio.file.Files

internal fun scriptMain(expression: String) =
    """
namespace scratch

pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {
    let result = $expression
    std.sys.Stdio.write_out("${'$'}{result}\n")?
}
"""
        .trimIndent() + "\n"

internal fun docSamples(text: String): List<String> {
    val cleaned =
        text.lines().joinToString("\n") { it.trimStart().removePrefix("///").removePrefix(" ") }
    return Regex("""(?ms)^```blood[ \t]*\n(.*?)^```[ \t]*$""")
        .findAll(cleaned)
        .map { it.groupValues[1] }
        .toList()
}

private val hintKey = Key.create<Inlay<*>>("blood.result")

internal fun BloodContext.playground() {
    val modes =
        listOf(
            "New scratch file",
            "Run scratch file",
            "Evaluate selected standalone expression",
            "Run documentation example",
            "Open runnable example…",
        )
    choose("Blood Playground", modes) { choice ->
        val i = modes.indexOf(choice)
        if (i == 0) {
            show("Scratch.blood", scriptMain("2u64 + 3u64"), true)
            return@choose
        }
        if (i == 4) {
            choose("Runnable examples · edit, then Run scratch file", examples.keys.toList()) { name
                ->
                show(name + ".blood", examples.getValue(name), true)
            }
            return@choose
        }
        val ed = editor ?: error("Open a scratch file or select an expression.")
        val stamp = ed.document.modificationStamp
        val line = ed.caretModel.logicalPosition.line
        fun run(body: String) {
            val folder = Files.createTempDirectory("blood-scratch").toFile()
            folder.deleteOnExit()
            val f = folder.resolve("scratch.blood")
            f.writeText(body)
            f.deleteOnExit()
            val test = Regex("""(?m)^\s*(?:test|prop)\s+""").containsMatchIn(uiCode(body))
            if (test)
                folder.resolve("package.blood").apply {
                    writeText("Package { name: \"scratch\", version: \"0.1.0\" }\n")
                    deleteOnExit()
                }
            cli(
                if (test) listOf("test") else listOf("run", f.name),
                folder,
                acceptFailure = true,
            ) { out ->
                val value = out.trim()
                if (
                    ed.isDisposed ||
                        stamp != ed.document.modificationStamp ||
                        value.length > 100 ||
                        value.isEmpty() ||
                        '\n' in value
                )
                    show("Scratch results.txt", out.ifEmpty { "Completed without output." })
                else {
                    ed.getUserData(hintKey)?.dispose()
                    val inlay =
                        ed.inlayModel.addAfterLineEndElement(
                            ed.document.getLineEndOffset(line),
                            true,
                            object : EditorCustomElementRenderer {
                                val label = "    = $value"

                                override fun calcWidthInPixels(inlay: Inlay<*>) =
                                    ed.contentComponent
                                        .getFontMetrics(
                                            ed.colorsScheme.getFont(EditorFontType.PLAIN)
                                        )
                                        .stringWidth(label)

                                override fun paint(
                                    inlay: Inlay<*>,
                                    g: Graphics,
                                    r: Rectangle,
                                    a: com.intellij.openapi.editor.markup.TextAttributes,
                                ) {
                                    g.color = JBColor.GRAY
                                    g.font = ed.colorsScheme.getFont(EditorFontType.PLAIN)
                                    g.drawString(label, r.x, r.y + ed.ascent)
                                }
                            },
                        )
                    ed.putUserData(hintKey, inlay)
                }
            }
        }
        when (i) {
            1 -> run(text)
            2 ->
                run(
                    scriptMain(
                        ed.selectionModel.selectedText
                            ?: error("Select a self-contained Blood expression.")
                    )
                )
            else -> choose("Documentation Examples", docSamples(text)) { run(it) }
        }
    }
}

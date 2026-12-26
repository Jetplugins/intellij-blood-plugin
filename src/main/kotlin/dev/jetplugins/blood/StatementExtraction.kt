package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

/** A straight-line group of immutable calculations with one live result. */
object StatementExtraction {
    private val declaration =
        Regex(
            """let\s+([A-Za-z_]\w*)\s*:\s*([ui](?:8|16|32|64)|f32|f64)\s*=\s*(\w+(?:\s*[-+*/%]\s*\w+)*)\s*;?"""
        )

    fun extract(file: PsiFile, range: TextRange, name: String): List<Edit> {
        val source = file.text
        require(valid(name) && file.names().none { it.name == name }) {
            "Choose a new function name"
        }
        val selected = range.substring(source)
        val text = selected.trim()
        val rows = text.lines().map { it.trim() }
        require(rows.size >= 2) { "Select complete typed let statements" }
        val bindings = rows.map {
            requireNotNull(declaration.matchEntire(it)) {
                "Select consecutive numeric let statements with explicit types"
            }
        }
        val start = range.startOffset + selected.indexOf(text)
        val end = start + text.length
        val line = source.lastIndexOf('\n', start - 1) + 1
        require(
            source.substring(line, start).isBlank() &&
                source.substring(end).substringBefore('\n').isBlank()
        ) {
            "Select whole statements"
        }
        val function =
            file.names().singleOrNull {
                it.kind == "fn" &&
                    it.ownerBlock() == null &&
                    it.body()?.textRange?.contains(TextRange(start, end)) == true
            }
        require(function != null) { "Select statements within one function" }
        val body = requireNotNull(function.body())
        val declarations =
            file.names().filter { it.kind == "let" && it.textOffset in start until end }
        require(
            declarations.size == bindings.size &&
                declarations.map { it.name }.distinct().size == bindings.size &&
                declarations.all { it.ownerBlock() == body }
        ) {
            "Choose distinct bindings in the outer function body"
        }
        val after = source.substring(end, body.textRange.endOffset)
        require('$' !in after && "=>" !in after) {
            "Check captures and interpolation following these statements"
        }
        val live = declarations.filter { decl ->
            file.names().any {
                it.textOffset >= end && it.name == decl.name && it.reference?.resolve() == decl
            }
        }
        require(live.size == 1) {
            "Exactly one of the selected bindings must be used after the selection"
        }
        val result = live.single()
        val type = bindings[declarations.indexOf(result)].groupValues[2]
        val captures = linkedMapOf<String, String>()
        for (ref in file.names().filter { it.textOffset in start until end && it.kind == null }) {
            if (ref.prevCode()?.text == ":") continue
            val target = ref.target()
            require(target != null && target.kind in listOf("parameter", "let")) {
                "Only numeric parameters and locals can be captured"
            }
            if (target in declarations) continue
            val colon = (if (target.kind == "parameter") target else target.parent).nextCode()
            val captureType = colon?.nextCode()?.text
            require(
                colon?.text == ":" &&
                    captureType != null &&
                    captureType.matches(Regex("[ui](8|16|32|64)|f32|f64"))
            ) {
                "Give captured values explicit numeric types"
            }
            captures[ref.name] = captureType
        }
        val params = captures.entries.joinToString { it.key + ": " + it.value }
        val helper =
            "priv fn " +
                name +
                "(" +
                params +
                ") -> " +
                type +
                " {\n" +
                rows.joinToString("\n") { "    " + it } +
                "\n    " +
                result.name +
                "\n}\n\n"
        val insertion = Structure.range(function).startOffset
        val call =
            "let " +
                result.name +
                ": " +
                type +
                " = " +
                name +
                captures.keys.joinToString(", ", "(", ")")
        return listOf(
            Edit(TextRange(insertion, insertion), helper),
            Edit(TextRange(start, end), call),
        )
    }
}

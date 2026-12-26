package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import dev.jetplugins.blood.generated.BloodTypes as T

/** Keep the effect boundary on both sides of the extracted call. */
internal object CallExtraction {
    private val call = Regex("""([A-Za-z_]\w*(?:\.\w+)*)\(([^()]*)\)(\?)?""")

    fun extract(file: PsiFile, range: TextRange, name: String, insertion: Int): List<Edit>? {
        val expression = range.substring(file.text)
        val match = call.matchEntire(expression) ?: return null
        val id =
            file.names().firstOrNull {
                it.textOffset == range.startOffset + match.groupValues[1].lastIndexOf('.') + 1
            }
        require(id != null) { "Select a named call" }
        val target = id.target()
        require(
            target?.kind == "fn" &&
                target.parent.children.none { it.node.elementType == T.GENERIC_PARAMS }
        ) {
            "Select a resolved non-generic function"
        }
        val fn = requireNotNull(target)
        val body = requireNotNull(fn.body()) { "The function needs a complete body" }
        val header = fileHeader(fn, body.textOffset)
        val effects = Regex("""\b(needs|fails)\s*\{[^{}]*}""").findAll(header).toList()
        val failure = effects.any { it.groupValues[1] == "fails" }
        require(
            failure == expression.endsWith('?') &&
                header.none { it == '\n' && "//" in header } &&
                !Regex("""\b(from|where|requires|ensures|view)\b""").containsMatchIn(header)
        ) {
            "Select a simple call and preserve failure propagation"
        }
        val result = MemberTypes.result(fn)
        require(result != null || "->" !in header) { "Unsupported return type" }
        val params = linkedMapOf<String, String>()
        val visible = ScopeResolver.visible(id)
        require(
            match.groupValues[2].isBlank() ||
                match.groupValues[2].split(',').all { it.trim().matches(Regex("""\w+""")) }
        ) {
            "Extract a call with simple borrowed arguments"
        }
        for (use in file.names().filter { range.contains(it.textRange) }) {
            val decl = use.target()
            if (decl?.isLocal != true) continue
            require(decl.kind in setOf("let", "parameter")) { "Unsupported capture" }
            val type =
                requireNotNull(MemberTypes.binding(decl, visible)) {
                    "Cannot infer the type of " + use.name
                }
            require(type != "view" && type != "mut") { "Extract only borrowed values" }
            params[use.name] = type
        }
        val signature = params.entries.joinToString { it.key + ": " + it.value }
        val output = result?.let { " -> " + it }.orEmpty()
        val clauses = effects.joinToString("") { " " + it.value }
        val helper = "priv fn $name($signature)$output$clauses {\n    $expression\n}\n\n"
        val replacement = name + params.keys.joinToString(", ", "(", ")") + if (failure) "?" else ""
        return listOf(Edit(TextRange(insertion, insertion), helper, true), Edit(range, replacement))
    }

    private fun fileHeader(fn: NameNode, end: Int) =
        fn.containingFile.text.substring(fn.parent.textRange.endOffset, end)
}

package dev.jetplugins.blood

import com.intellij.openapi.project.DumbService
import com.intellij.psi.*
import com.intellij.psi.search.*
import dev.jetplugins.blood.generated.BloodTypes as T

data class Parameter(
    val original: String?,
    val name: String,
    val type: String,
    val value: String = "",
)

fun NameNode.body(): PsiElement? {
    if (kind !in typeKinds && kind != "fn") return null
    return generateSequence(parent.nextCode()) { it.nextCode() }
        .takeWhile {
            it.node.elementType !in setOf(T.FUNCTION, T.DECLARATION, T.NAMESPACE_DECL, T.TEST_CASE)
        }
        .firstOrNull {
            it.node.elementType == T.BLOCK &&
                it.prevCode()?.text !in listOf("needs", "fails", "requires", "ensures", "from")
        }
}

internal fun PsiFile.packageFiles(): List<PsiFile> {
    checkReady()
    val pkg = virtualFile?.manifest()
    return (listOf(this) +
            FileTypeIndex.getFiles(BloodFileType, GlobalSearchScope.projectScope(project))
                .filter { it.manifest() == pkg }
                .mapNotNull { manager.findFile(it) })
        .distinct()
}

private fun PsiFile.checkReady() =
    require(!DumbService.isDumb(project)) { "Wait for indexing to finish" }

object Migration {
    private val simple = Regex("""[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*""")
    private val atom = Regex("""(?:[A-Za-z_]\w*|-?\d+(?:[ui](?:8|16|32|64))?|"[^"$\\\n]*")""")

    private fun parts(group: PsiElement, types: Boolean): List<String> {
        require(
            group.node.elementType == T.ARGUMENTS &&
                group.text.endsWith(')') &&
                !group.text.contains("//")
        ) {
            "Complete the argument list and move comments outside it"
        }
        val result = mutableListOf<String>()
        var depth = 0
        var start = 1
        for (node in generateSequence(group.firstChild.nextSibling) { it.nextSibling }) {
            if (types && node.text == "<") depth++
            if (types && node.text == ">") depth--
            if ((node.text == "," && depth == 0) || node.text == ")") {
                val part = group.text.substring(start, node.startOffsetInParent).trim()
                require(part.isNotEmpty() || node.text == ")") { "Missing argument" }
                if (part.isNotEmpty()) result += part
                start = node.startOffsetInParent + 1
            }
        }
        require(depth == 0) { "Unbalanced type arguments" }
        return result
    }

    fun parameters(fn: NameNode): List<Parameter> {
        require(
            fn.kind == "fn" &&
                fn.ownerBlock() == null &&
                fn.parent.children.filterIsInstance<NameNode>().size == 1 &&
                fn.body() != null
        ) {
            "Choose a top-level function without a receiver"
        }
        return parts(fn.parent.lastChild, true).map {
            val name = it.substringBefore(':').trim()
            require(valid(name) && ':' in it) {
                "Only named parameters without modifiers are supported"
            }
            Parameter(name, name, it.substringAfter(':').trim())
        }
    }

    fun signature(fn: NameNode, rows: List<Parameter>): Map<PsiFile, List<Edit>> {
        val original = parameters(fn)
        val file = fn.containingFile
        val body = requireNotNull(fn.body())
        val names = rows.map { it.name }
        val retained = rows.mapNotNull { it.original }
        require(
            names.all(::valid) &&
                names.distinct().size == names.size &&
                retained.distinct().size == retained.size
        ) {
            "Use unique Blood parameter names"
        }
        val arguments = fn.parent.lastChild
        val edits =
            linkedMapOf(
                file to
                    mutableListOf(
                        Edit(
                            arguments.textRange,
                            rows.joinToString(", ", "(", ")") { it.name + ": " + it.type },
                        )
                    )
            )
        val hasCompiler =
            file.virtualFile?.manifest() != null && file.project.tools().binary().isNotBlank()
        for (row in rows) {
            val old = original.singleOrNull { it.name == row.original }
            require(row.original == null || old != null) { "Unknown parameter" }
            if (old?.type != row.type) {
                require(simple.matches(row.type) && row.type !in keywords) { "Enter a type name" }
                require(hasCompiler || old == null && row.type in primitives) {
                    "Configure Blood for type changes"
                }
            }
            if (row.name != row.original)
                require(
                    file.names().none {
                        body.textRange.contains(it.textRange) && it.name == row.name
                    }
                ) {
                    "That name is already used in the body"
                }
            if (row.original == null) {
                require(
                    atom.matches(row.value) &&
                        (row.value.first().let { it.isDigit() || it == '"' || it == '-' } ||
                            row.value in listOf("true", "false"))
                ) {
                    "Supply a literal for each new argument"
                }
            }
        }
        for (old in original) {
            val replacement = rows.find { it.original == old.name }?.name
            if (old.name == replacement) continue
            val decl =
                arguments.children.filterIsInstance<NameNode>().singleOrNull {
                    it.kind == "parameter" && it.name == old.name
                }
            require(decl != null) { "Ambiguous parameter" }
            val sites =
                file.names().filter {
                    body.textRange.contains(it.textRange) &&
                        it.name == old.name &&
                        it.reference?.resolve() == decl
                }
            require(replacement != null || sites.isEmpty()) {
                "Remove uses of " + old.name + " before deleting it"
            }
            require(!body.text.contains('$') && !body.text.contains("=>")) {
                "Check interpolation and closure captures before renaming or removing parameters"
            }
            for (site in sites) edits
                .getValue(file)
                .add(Edit(site.textRange, requireNotNull(replacement)))
        }
        val orderChanged = retained != original.map { it.name } || rows.size != original.size
        if (!orderChanged) return edits
        val positions = original.map { it.name }
        val files = file.packageFiles()
        for (other in files) {
            if (!other.text.contains(fn.name)) continue
            require(
                !other.text.contains("$" + "{" + fn.name) &&
                    !Regex("""\$\{[^}]*\b""" + Regex.escape(fn.name) + """\b""")
                        .containsMatchIn(other.text)
            ) {
                "Check interpolated calls first"
            }
            for (use in other.names().filter { it.name == fn.name && it.kind == null }) {
                val resolved = use.reference?.resolve()
                require(resolved != null) { "Unresolved reference in " + other.name }
                if (resolved != fn) continue
                val group = use.nextCode()
                require(group?.node?.elementType == T.ARGUMENTS) {
                    "Function values cannot be migrated automatically"
                }
                val values = parts(requireNotNull(group), false)
                require(values.size == positions.size && values.all { atom.matches(it) }) {
                    "Only direct calls with simple arguments can be migrated safely"
                }
                val update =
                    rows.joinToString(", ", "(", ")") { p ->
                        p.original?.let { values[positions.indexOf(it)] } ?: p.value
                    }
                edits.getOrPut(other) { mutableListOf() }.add(Edit(group.textRange, update))
            }
        }
        return edits
    }
}

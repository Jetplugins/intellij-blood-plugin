package dev.jetplugins.blood

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.ui.*
import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.ui.dsl.builder.*
import dev.jetplugins.blood.generated.BloodTypes as T

object Structure {
    fun range(n: NameNode): TextRange {
        require(
            n.ownerBlock() == null && n.kind in setOf("fn", "struct", "enum", "trait", "const")
        ) {
            "Choose a top-level function, constant or type"
        }
        val source = n.containingFile.text
        val start = n.parent.textOffset
        var first = source.lastIndexOf('\n', start - 1) + 1
        require(source.substring(first, start).trim() in setOf("priv", "pub", "")) {
            "The declaration must start on its own line"
        }
        while (first > 0) {
            val line = source.lastIndexOf('\n', first - 2) + 1
            val prefix = source.substring(line, first).trim()
            if (!prefix.startsWith("///") && !prefix.startsWith("@")) break
            first = line
        }
        val end =
            if (n.kind == "const") {
                val line = source.substring(start).substringBefore('\n')
                require(
                    line.matches(
                        Regex("""const\s+\w+\s*:\s*\w+\s*=\s*(?:true|false|\d+\w*|"[^"$\\]*")""")
                    )
                ) {
                    "Select a literal constant"
                }
                start + line.length
            } else requireNotNull(n.body()) { "Complete the declaration first" }.textRange.endOffset
        val last = source.indexOf('\n', end).let { if (it < 0) source.length else it + 1 }
        require(source.substring(end, last).trim().let { it.isBlank() || it.startsWith("//") }) {
            "Keep following code on a separate line"
        }
        return TextRange(first, last)
    }

    fun canDelete(n: NameNode): TextRange? {
        if (
            !n.privateItem() ||
                n.ownerBlock() != null ||
                n.kind !in setOf("fn", "struct", "enum", "trait", "const") ||
                com.intellij.openapi.project.DumbService.isDumb(n.project)
        )
            return null
        val range =
            try {
                range(n)
            } catch (_: IllegalArgumentException) {
                return null
            }
        if (
            n.parent.children.filterIsInstance<NameNode>().size != 1 ||
                range.substring(n.containingFile.text).contains("@")
        )
            return null
        if (
            ReferencesSearch.search(n, GlobalSearchScope.projectScope(n.project)).findFirst() !=
                null
        )
            return null
        if (
            n.kind in typeKinds &&
                (Conformance.parents(n).isNotEmpty() || Conformance.children(n).isNotEmpty())
        )
            return null
        // Leave unresolved occurrences alone until the compiler can prove they are unrelated.
        val occurrence = Regex("""(?<!\w)""" + Regex.escape(n.name) + """(?!\w)""")
        return range.takeIf {
            n.containingFile.packageFiles().all { file ->
                val source =
                    if (file == n.containingFile)
                        file.text.removeRange(range.startOffset, range.endOffset)
                    else file.text
                !occurrence.containsMatchIn(source)
            }
        }
    }

    fun targets(n: NameNode): List<PsiFile> {
        val source = n.containingFile
        val ns = source.ns(n.textOffset)
        return source
            .packageFiles()
            .filter { file ->
                file != source &&
                    file.name !in listOf("package.blood", "workspace.blood") &&
                    file.isWritable &&
                    file.ns(file.textLength) == ns &&
                    file.names().none {
                        it.kind != null && it.ownerBlock() == null && it.name == n.name
                    }
            }
            .sortedBy { it.virtualFile.path }
    }

    fun move(n: NameNode, to: PsiFile): Map<PsiFile, List<Edit>> {
        val range = range(n)
        require(to in targets(n)) { "Choose a different file in this package and namespace" }
        require(n.parent.children.filterIsInstance<NameNode>().size == 1) {
            "Move free declarations without receivers"
        }
        val source = n.containingFile
        require(
            source.names().none {
                it.kind == "fn" &&
                    it.privateItem() &&
                    it.parent.children.filterIsInstance<NameNode>().size > 1 &&
                    range.substring(source.text).contains(it.name)
            }
        ) {
            "Check file-private method calls before moving"
        }
        val point = to.textLength
        val gap =
            if (to.text.isBlank() || to.text.endsWith("\n\n")) ""
            else if (to.text.endsWith('\n')) "\n" else "\n\n"
        return linkedMapOf(
            source to listOf(Edit(range, "")),
            to to
                listOf(
                    Edit(
                        TextRange(point, point),
                        gap + range.substring(source.text).trimEnd() + "\n",
                    )
                ),
        )
    }

    fun extractTrait(n: NameNode, name: String): Map<PsiFile, List<Edit>> {
        require(
            n.kind == "struct" &&
                n.ownerBlock() == null &&
                n.parent.nextCode()?.node?.elementType == T.BLOCK &&
                n.parent.lastChild.node.elementType != T.GENERIC_PARAMS
        ) {
            "Choose a non-generic struct"
        }
        val file = n.containingFile
        val files = file.packageFiles()
        require(valid(name) && files.none { f -> f.names().any { it.name == name } }) {
            "Use a new trait name"
        }
        val methods =
            file.names().filter {
                it.kind == "fn" &&
                    it.ownerBlock() == null &&
                    !it.privateItem() &&
                    it.parent.text.startsWith("fn " + n.name + ".") &&
                    file.ns(it.textOffset) == file.ns(n.textOffset)
            }
        val declarations = mutableListOf<String>()
        val implementations = mutableListOf<String>()
        for (method in methods) {
            val arg = method.parent.lastChild
            if (arg.node.elementType != T.ARGUMENTS) continue
            val params =
                arg.text
                    .removeSurrounding("(", ")")
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            if (params.firstOrNull()?.substringAfter(':', "")?.trim() != n.name) continue
            val body = method.body() ?: continue
            val suffix =
                file.text.substring(method.parent.textRange.endOffset, body.textOffset).trim()
            require(
                params.all { it.matches(Regex("""\w+\s*:\s*\w+""")) } &&
                    (suffix.isEmpty() || suffix.matches(Regex("""->\s*\w+""")))
            ) {
                "Only methods with simple types and no effects can be extracted"
            }
            val signature =
                "fn " +
                    method.name +
                    params.joinToString(", ", "(", ")") +
                    if (suffix.isBlank()) "" else " " + suffix
            declarations +=
                "    " +
                    signature.replaceFirst(
                        Regex(""":\s*""" + Regex.escape(n.name) + """\b"""),
                        ": Self",
                    )
            val call =
                n.name +
                    "." +
                    method.name +
                    params.joinToString(", ", "(", ")") { it.substringBefore(':').trim() }
            implementations += "    " + signature + " { " + call + " }"
        }
        require(declarations.isNotEmpty()) {
            "Add a public companion method with a " + n.name + " receiver in this file first"
        }
        val result =
            "\n\n" +
                (if (n.privateItem()) "priv" else "pub") +
                " trait " +
                name +
                " {\n" +
                declarations.joinToString("\n") +
                "\n}\n\nimpl " +
                name +
                " for " +
                n.name +
                " {\n" +
                implementations.joinToString("\n") +
                "\n}\n"
        val end = range(n).endOffset
        return mapOf(file to listOf(Edit(TextRange(end, end), result)))
    }
}

abstract class StructuralAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible =
            e.getData(CommonDataKeys.PSI_FILE) is BloodFile &&
                e.getData(CommonDataKeys.EDITOR) != null
    }

    final override fun actionPerformed(e: AnActionEvent) {
        val file = e.getData(CommonDataKeys.PSI_FILE) as? BloodFile ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        guarded(file.project) {
            val node = file.findElementAt(editor.caretModel.offset)?.target()
            run(requireNotNull(node) { "Place the caret on a Blood declaration" })
        }
    }

    abstract fun run(n: NameNode)
}

class MoveDeclaration : StructuralAction() {
    override fun run(n: NameNode) {
        Structure.range(n)
        val targets = Structure.targets(n)
        require(targets.isNotEmpty()) { "Create another Blood file in this namespace first" }
        val names =
            targets
                .map {
                    it.virtualFile.presentableUrl
                        .removePrefix(n.project.basePath.orEmpty())
                        .trimStart('/', '\\')
                }
                .toTypedArray()
        val chooser = ComboBox(names)
        val dialog =
            object : DialogWrapper(n.project) {
                init {
                    title = "Move Blood Declaration"
                    setOKButtonText("Preview Changes")
                    init()
                }

                override fun getPreferredFocusedComponent() = chooser

                override fun createCenterPanel() = panel {
                    row("Move " + n.name + " to:") {
                        cell(chooser).align(AlignX.FILL).resizableColumn()
                    }
                    row { comment("Choose a file in the same package and namespace.") }
                }
            }
        if (dialog.showAndGet())
            review("Move Blood Declaration", Structure.move(n, targets[chooser.selectedIndex]))
    }
}

class ExtractTrait : StructuralAction() {
    override fun run(n: NameNode) {
        val name =
            Messages.showInputDialog(n.project, "Trait name", "Extract Blood Trait", null) ?: return
        review("Extract Blood Trait", Structure.extractTrait(n, name))
    }
}

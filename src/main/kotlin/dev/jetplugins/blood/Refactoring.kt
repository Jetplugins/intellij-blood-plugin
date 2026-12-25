package dev.jetplugins.blood

import com.intellij.diff.*
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.lang.refactoring.*
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.*
import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.refactoring.RefactoringActionHandler
import com.intellij.refactoring.changeSignature.ChangeSignatureHandler
import dev.jetplugins.blood.generated.BloodTypes as T
import java.awt.Dimension
import javax.swing.JComponent

class BloodNames : NamesValidator {
    override fun isKeyword(name: String, project: Project?) = name in keywords

    override fun isIdentifier(name: String, project: Project?) = valid(name)
}

private fun valid(name: String) =
    name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) && name !in keywords && name != "_"

private fun PsiElement.target(): NameNode? {
    val n =
        generateSequence(this) { it.parent }.filterIsInstance<NameNode>().firstOrNull()
            ?: return null
    return if (n.kind != null) n else n.reference?.resolve() as? NameNode
}

data class Edit(val range: TextRange, val replacement: String)

fun applyEdits(source: String, edits: List<Edit>): String {
    val result = StringBuilder(source)
    var limit = source.length
    for (edit in edits.sortedByDescending { it.range.startOffset }) {
        require(edit.range.endOffset <= limit) { "Overlapping changes cannot be applied safely" }
        result.replace(edit.range.startOffset, edit.range.endOffset, edit.replacement)
        limit = edit.range.startOffset
    }
    return result.toString()
}

private class Preview(project: Project, titleText: String, old: String, new: String) :
    DialogWrapper(project) {
    private val viewer = DiffManager.getInstance().createRequestPanel(project, disposable, null)

    init {
        title = titleText
        setOKButtonText("Refactor")
        val contents = DiffContentFactory.getInstance()
        viewer.setRequest(
            SimpleDiffRequest(
                titleText,
                contents.create(project, old, BloodFileType),
                contents.create(project, new, BloodFileType),
                "Current",
                "Proposed",
            )
        )
        init()
    }

    override fun createCenterPanel(): JComponent =
        viewer.component.apply { preferredSize = Dimension(860, 520) }
}

private fun preview(file: PsiFile, title: String, edits: List<Edit>) {
    val project = file.project
    val doc = PsiDocumentManager.getInstance(project).getDocument(file) ?: return
    val stamp = doc.modificationStamp
    val source = doc.text
    val result = applyEdits(source, edits)
    if (result == source || !Preview(project, title, source, result).showAndGet()) return
    if (!checkProposal(file, result)) return
    if (
        !com.intellij.openapi.fileEditor.FileDocumentManager.getInstance()
            .requestWriting(doc, project)
    )
        return
    WriteCommandAction.runWriteCommandAction(
        project,
        title,
        null,
        Runnable {
            require(stamp == doc.modificationStamp) {
                "Source changed while reviewing edits. Try again."
            }
            for (edit in edits.sortedByDescending { it.range.startOffset }) doc.replaceString(
                edit.range.startOffset,
                edit.range.endOffset,
                edit.replacement,
            )
            PsiDocumentManager.getInstance(project).commitDocument(doc)
        },
        file,
    )
}

private fun guarded(project: Project, block: () -> Unit) {
    try {
        block()
    } catch (e: IllegalArgumentException) {
        Messages.showErrorDialog(project, e.message.orEmpty(), "Blood Refactoring")
    }
}

private val literal = Regex("""(?:true|false|[0-9]+(?:u(?:8|16|32|64))?|"[^"$\\\n]*")""")

private fun infer(value: String): String =
    when {
        value.startsWith('"') -> "str"
        value == "true" || value == "false" -> "bool"
        'u' in value -> "u" + value.substringAfter('u')
        else -> "u64"
    }

object Transform {
    private fun calls(fn: NameNode): List<NameNode> {
        require(
            fn.kind == "fn" &&
                fn.privateItem() &&
                fn.parent.lastChild.node.elementType == T.ARGUMENTS &&
                fn.parent.children.filterIsInstance<NameNode>().size == 1
        ) {
            "Select a private, non-generic function without a receiver"
        }
        require(!com.intellij.openapi.project.DumbService.isDumb(fn.project)) {
            "Wait for indexing to finish"
        }
        val files = ScopeResolver.globals(fn.project).map { it.containingFile }.distinct()
        require(files.none { it != fn.containingFile && it.text.contains(fn.name) }) {
            "Other files may use this function"
        }
        val refs = fn.containingFile.names().filter { it != fn && it.name == fn.name }
        require(
            refs.all {
                it.prevCode()?.text != "." &&
                    it.reference?.resolve() == fn &&
                    it.nextCode()?.node?.elementType == T.ARGUMENTS
            }
        ) {
            "Only direct calls in this file can be migrated"
        }
        require(!fn.containingFile.text.contains("$" + "{")) {
            "Check string interpolation before transforming calls"
        }
        return refs
    }

    fun introduceParameter(file: PsiFile, range: TextRange, name: String): List<Edit> {
        val value = range.substring(file.text)
        require(
            literal.matches(value) &&
                !value.startsWith('"') &&
                file.findElementAt(range.startOffset)?.textRange == range
        ) {
            "Select a numeric or Boolean literal"
        }
        require(valid(name) && file.names().none { it.name == name }) {
            "Choose a unique parameter name"
        }
        val fn = file.names().lastOrNull { it.kind == "fn" && it.textOffset < range.startOffset }
        require(fn != null && fn.parent.textRange.endOffset < range.startOffset) {
            "Select a literal in a function body"
        }
        val group =
            generateSequence(fn.parent.nextCode()) { it.nextCode() }
                .takeWhile { it.node.elementType != T.FUNCTION }
                .firstOrNull { it.node.elementType == T.BLOCK }
        require(group != null && group.textRange.contains(range)) {
            "Select a literal in a function without effect clauses"
        }
        fun append(args: PsiElement, addition: String): Edit {
            require(args.text.endsWith(")") && !args.text.contains("//")) {
                "Use a complete argument list without comments"
            }
            val before = args.text.dropLast(1).trimEnd()
            val delimiter =
                when {
                    before.endsWith("(") -> ""
                    before.endsWith(",") -> " "
                    else -> ", "
                }
            val end = args.textRange.endOffset - 1
            return Edit(TextRange(end, end), delimiter + addition)
        }
        return listOf(append(fn.parent.lastChild, name + ": " + infer(value)), Edit(range, name)) +
            calls(fn).map { append(it.nextCode()!!, value) }
    }

    fun inlineFunction(fn: NameNode): List<Edit> {
        val refs = calls(fn)
        require(refs.isNotEmpty()) { "No direct calls were found" }
        val parameters =
            fn.parent.lastChild.text
                .drop(1)
                .dropLast(1)
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        require(parameters.all { it.matches(Regex("""\w+\s*:\s*u64""")) }) {
            "Only plain u64 parameters can be inlined"
        }
        val names = parameters.map { it.substringBefore(':').trim() }
        val arrow = fn.parent.nextCode()
        val type = arrow?.nextCode()
        val block = type?.nextCode()
        require(
            arrow?.text == "->" &&
                type?.text == "u64" &&
                block != null &&
                block.node.elementType == T.BLOCK
        ) {
            "Expected a single u64 expression without effects"
        }
        val expression = block.text.drop(1).dropLast(1).trim()
        require(
            expression.matches(Regex("""\w+(?:\s*[-+*/]\s*\w+)*""")) && !expression.contains("//")
        ) {
            "Only arithmetic expressions can be inlined"
        }
        val start = fn.parent.prevCode()!!.textOffset
        val file = fn.containingFile
        val before = file.text.substring(0, start).trimEnd().substringAfterLast('\n').trimStart()
        require(!before.startsWith("///") && !before.startsWith("@")) {
            "Do not inline a documented or attributed declaration"
        }
        val words = Regex("""\w+""")
        require(
            words.findAll(expression).all { it.value in names || it.value.all(Char::isDigit) }
        ) {
            "Cannot capture external bindings"
        }
        return listOf(Edit(TextRange(start, block.textRange.endOffset), "")) +
            refs.map { ref ->
                val args = ref.nextCode()!!
                val values =
                    args.text
                        .drop(1)
                        .dropLast(1)
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                require(values.size == names.size && values.all { it.matches(Regex("""\w+""")) }) {
                    "Arguments must be identifiers or integer literals"
                }
                val map = names.zip(values).toMap()
                val body = words.replace(expression) { map[it.value] ?: it.value }
                Edit(TextRange(ref.textOffset, args.textRange.endOffset), "(" + body + ")")
            }
    }

    fun extract(
        file: PsiFile,
        range: TextRange,
        name: String,
        function: Boolean,
        constant: Boolean,
    ): List<Edit> {
        val text = file.text
        require(valid(name) && file.names().none { it.text == name }) {
            "Choose a unique Blood identifier"
        }
        val value = range.substring(text)
        require(value.isNotBlank() && '\n' !in value) { "Select a single expression" }
        val first = file.findElementAt(range.startOffset) ?: error("Invalid selection")
        val last = file.findElementAt(range.endOffset - 1)
        require(
            first.textOffset == range.startOffset &&
                last?.textRange?.endOffset == range.endOffset &&
                first.ownerBlock() != null &&
                first.ownerBlock() == last.ownerBlock()
        ) {
            "Select whole tokens inside a function body"
        }
        val line = text.lastIndexOf('\n', range.startOffset - 1) + 1
        val prefix = text.substring(line, range.startOffset)
        require(prefix.trim().matches(Regex("""(?:let\s+\w+\s*=|return|assert)?"""))) {
            "Select a complete initializer, return value or standalone expression"
        }
        val rest = text.substring(range.endOffset).substringBefore('\n').trimStart()
        require(rest.isBlank() || rest == ";" || rest.startsWith("//")) {
            "Select the complete expression"
        }
        val indent = prefix.takeWhile { it.isWhitespace() }
        if (!function && !constant)
            return listOf(
                Edit(TextRange(line, line), indent + "let $name = $value\n"),
                Edit(range, name),
            )
        val fn = file.names().lastOrNull { it.kind == "fn" && it.textOffset < range.startOffset }
        require(fn != null && fn.ownerBlock() == null) {
            "Select an expression inside a top-level function"
        }
        val insertion = text.lastIndexOf('\n', fn.textOffset - 1) + 1
        require(
            !text.take(insertion).trimEnd().substringAfterLast('\n').trimStart().let {
                it.startsWith("@") || it.startsWith("///")
            }
        ) {
            "Extract from a function without attached attributes or documentation"
        }
        val params = linkedMapOf<String, String>()
        if (!literal.matches(value)) {
            require(function && value.matches(Regex("""\w+(?:\s*[+*\/-]\s*\w+)*"""))) {
                "Use a literal or a simple arithmetic expression"
            }
            for (use in file.names().filter { range.contains(it.textRange) }) {
                val decl = use.target()
                val type = decl?.nextCode()?.nextCode()?.text
                require(decl?.kind == "parameter" && type == "u64") {
                    "Only u64 parameter captures are supported"
                }
                params[use.name] = "u64"
            }
        }
        val type = if (literal.matches(value)) infer(value) else "u64"
        val declaration =
            if (function)
                "priv fn $name(" +
                    params.map { it.key + ": " + it.value }.joinToString() +
                    ") -> $type {\n    $value\n}\n\n"
            else "priv const $name: $type = $value\n\n"
        val replacement = if (function) name + "(" + params.keys.joinToString() + ")" else name
        return listOf(Edit(TextRange(insertion, insertion), declaration), Edit(range, replacement))
    }

    fun inline(decl: NameNode): List<Edit> {
        val file = decl.containingFile
        val text = file.text
        require(decl.kind == "let") { "Choose an immutable literal binding" }
        val start = text.lastIndexOf('\n', decl.textOffset - 1) + 1
        val line = text.substring(start).substringBefore('\n')
        val value = line.substringAfter('=', "").trim().removeSuffix(";")
        require(
            line.substringBefore('=').trim() == "let " + decl.name &&
                literal.matches(value) &&
                !value.startsWith('"')
        ) {
            "Only unmodified numeric and Boolean literal bindings can be inlined"
        }
        val uses = file.names().filter { it.name == decl.name && it.reference?.resolve() == decl }
        require(
            uses.isNotEmpty() &&
                uses.none {
                    it.nextCode()?.text in listOf("=", "+=", "-=", "*=", "/=") ||
                        it.prevCode()?.text in listOf("mut", "move")
                }
        ) {
            "Binding is unused or modified"
        }
        require(!text.contains("$" + decl.name) && !text.contains("$" + "{")) {
            "Check string interpolation before inlining"
        }
        return uses.map { Edit(it.textRange, value) } +
            Edit(TextRange(start, (start + line.length + 1).coerceAtMost(text.length)), "")
    }

    fun signature(decl: NameNode, order: List<String>): List<Edit> {
        require(
            decl.kind == "fn" &&
                decl.privateItem() &&
                decl.parent.children.filterIsInstance<NameNode>().size == 1
        ) {
            "Select a private function without a receiver"
        }
        val args = decl.parent.lastChild
        require(args.node.elementType == T.ARGUMENTS) { "Generic signatures are unsupported" }
        val current = args.text.drop(1).dropLast(1).split(',').map { it.trim() }
        require(current.all { it.matches(Regex("""\w+\s*:\s*\w+""")) }) {
            "Use plain typed parameters"
        }
        val names = current.map { it.substringBefore(':').trim() }
        require(order.size == names.size && names.toSet() == order.toSet()) {
            "Enter each parameter name exactly once"
        }
        val positions = order.map { names.indexOf(it) }
        fun reorder(group: PsiElement, values: List<String>) =
            Edit(group.textRange, positions.joinToString(", ", "(", ")") { values[it] })
        val refs = calls(decl)
        return listOf(reorder(args, current)) +
            refs.map { ref ->
                val call = ref.nextCode()
                require(
                    ref.reference?.resolve() == decl &&
                        call != null &&
                        call.node.elementType == T.ARGUMENTS
                ) {
                    "Only direct calls can be changed"
                }
                val values = call.text.drop(1).dropLast(1).split(',').map { it.trim() }
                require(values.size == names.size && values.all { it.matches(Regex("""\w+""")) }) {
                    "Only simple arguments can be reordered without changing evaluation order"
                }
                reorder(call, values)
            }
    }
}

class Refactorings : RefactoringSupportProvider() {
    override fun isSafeDeleteAvailable(element: PsiElement) =
        element is NameNode && deletableRange(element) != null

    override fun getIntroduceVariableHandler() = Extraction("Introduce Variable")

    override fun getIntroduceParameterHandler() = Extraction("Introduce Parameter")

    override fun getIntroduceConstantHandler() = Extraction("Introduce Constant")

    override fun getExtractMethodHandler() = Extraction("Extract Function")

    override fun getChangeSignatureHandler() = Signature()
}

class Extraction(private val operation: String) : RefactoringActionHandler {
    override fun invoke(project: Project, editor: Editor, file: PsiFile, dataContext: DataContext) =
        guarded(project) {
            val selection = editor.selectionModel
            require(selection.hasSelection()) { "Select an expression to extract" }
            val range = TextRange(selection.selectionStart, selection.selectionEnd)
            val name = Messages.showInputDialog(project, "Name", operation, null) ?: return@guarded
            preview(
                file,
                operation,
                if (operation == "Introduce Parameter")
                    Transform.introduceParameter(file, range, name)
                else
                    Transform.extract(
                        file,
                        range,
                        name,
                        operation == "Extract Function",
                        operation == "Introduce Constant",
                    ),
            )
        }

    override fun invoke(
        project: Project,
        elements: Array<out PsiElement>,
        dataContext: DataContext,
    ) {
        Messages.showInfoMessage(project, "Select an expression in a Blood editor", operation)
    }
}

class Signature : ChangeSignatureHandler {
    override fun findTargetMember(element: PsiElement) =
        element.target()?.takeIf { it.kind == "fn" }

    override fun getTargetNotFoundMessage() = "Select a Blood function"

    override fun invoke(project: Project, editor: Editor, file: PsiFile, dataContext: DataContext) {
        file.findElementAt(editor.caretModel.offset)?.let {
            invoke(project, arrayOf(it), dataContext)
        }
    }

    override fun invoke(
        project: Project,
        elements: Array<out PsiElement>,
        dataContext: DataContext?,
    ) =
        guarded(project) {
            val fn = elements.singleOrNull()?.target()
            require(fn != null) { targetNotFoundMessage }
            val names =
                fn.parent.lastChild.children
                    .filterIsInstance<NameNode>()
                    .filter { it.kind == "parameter" }
                    .joinToString { it.name }
            val order =
                Messages.showInputDialog(
                    project,
                    "Parameter order",
                    "Change Signature",
                    null,
                    names,
                    null,
                ) ?: return@guarded
            preview(
                fn.containingFile,
                "Change Signature",
                Transform.signature(fn, order.split(',').map { it.trim() }),
            )
        }
}

class Inline : InlineActionHandler() {
    override fun isEnabledForLanguage(language: com.intellij.lang.Language) = language == Blood

    override fun canInlineElement(element: PsiElement) =
        element.language == Blood && element.target()?.kind in listOf("let", "fn")

    override fun inlineElement(project: Project, editor: Editor?, element: PsiElement) =
        guarded(project) {
            val n = element.target() ?: return@guarded
            if (n.kind == "fn")
                preview(n.containingFile, "Inline Function", Transform.inlineFunction(n))
            else preview(n.containingFile, "Inline Variable", Transform.inline(n))
        }
}

fun deletableRange(decl: NameNode): TextRange? {
    if (decl.kind != "let") return null
    val text = decl.containingFile.text
    val start = text.lastIndexOf('\n', decl.textOffset - 1) + 1
    val line = text.substring(start).substringBefore('\n')
    if (
        line.substringBefore('=').trim() != "let " + decl.name ||
            !literal.matches(line.substringAfter('=', "").trim().removeSuffix(";"))
    )
        return null
    if (Regex("\\b" + Regex.escape(decl.name) + "\\b").findAll(text).count() != 1) return null
    return TextRange(start, (start + line.length + 1).coerceAtMost(text.length))
}

class Rename : com.intellij.refactoring.rename.RenamePsiElementProcessor() {
    override fun canProcessElement(element: PsiElement) = element is NameNode

    override fun substituteElementToRename(element: PsiElement, editor: Editor?) = element.target()

    override fun findExistingNameConflicts(
        element: PsiElement,
        newName: String,
        conflicts: com.intellij.util.containers.MultiMap<PsiElement, String>,
    ) {
        if (!valid(newName)) conflicts.putValue(element, "Invalid Blood identifier")
        val n = element as? NameNode ?: return
        val existing = if (n.isLocal) n.containingFile.names() else ScopeResolver.globals(n.project)
        existing
            .filter {
                it != n &&
                    it.kind != null &&
                    it.name == newName &&
                    (n.isLocal ||
                        it.containingFile.ns(it.textOffset) == n.containingFile.ns(n.textOffset))
            }
            .forEach {
                conflicts.putValue(it, "The name '$newName' is already declared")
            }
    }
}

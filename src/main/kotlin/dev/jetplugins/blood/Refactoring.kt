package dev.jetplugins.blood

import com.intellij.lang.refactoring.*
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.*
import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.refactoring.RefactoringActionHandler
import com.intellij.refactoring.changeSignature.ChangeSignatureHandler
import dev.jetplugins.blood.engine.refactoring.extract.BloodRefactorText
import dev.jetplugins.blood.generated.BloodTypes as T

class BloodNames : NamesValidator {
    override fun isKeyword(name: String, project: Project?) =
        name in dev.jetplugins.blood.engine.BloodTypes.HARD_KEYWORDS

    override fun isIdentifier(name: String, project: Project?) = valid(name)
}

internal fun valid(name: String) =
    dev.jetplugins.blood.engine.refactoring.extract.BloodRefactorText.isValidIdentifier(name)

internal fun PsiElement.target(): NameNode? {
    val n =
        generateSequence(this) { it.parent }.filterIsInstance<NameNode>().firstOrNull()
            ?: return null
    return if (n.kind != null) n else n.reference?.resolve() as? NameNode
}

data class Edit(
    val range: TextRange,
    val replacement: String,
    val requiresCompiler: Boolean = false,
)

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

private fun preview(file: PsiFile, title: String, edits: List<Edit>) =
    review(title, mapOf(file to edits))

internal fun guarded(project: Project, block: () -> Unit) {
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

private val numbers = setOf("u8", "u16", "u32", "u64", "i8", "i16", "i32", "i64", "f32", "f64")

object Transform {
    private fun calls(fn: NameNode): List<NameNode> {
        require(
            fn.kind == "fn" &&
                fn.privateItem() &&
                fn.parent.children.none { it.node.elementType == T.GENERIC_PARAMS } &&
                fn.parent.lastChild.node.elementType == T.ARGUMENTS &&
                fn.parent.children.filterIsInstance<NameNode>().size == 1
        ) {
            "Select a private, non-generic function without a receiver"
        }
        require(!com.intellij.openapi.project.DumbService.isDumb(fn.project)) {
            "Wait for indexing to finish"
        }
        val files = fn.containingFile.packageFiles()
        val refs = mutableListOf<NameNode>()
        for (other in files) {
            if (!other.text.contains(fn.name)) continue
            require(
                !Regex("""\$\{[^}]*\b""" + Regex.escape(fn.name) + """\b""")
                    .containsMatchIn(other.text)
            ) {
                "Check interpolated calls before inlining"
            }
            for (use in other.names().filter { it.name == fn.name && it.kind == null }) {
                val target = use.reference?.resolve()
                require(target != null) { "Check unresolved references before inlining" }
                if (target != fn) continue
                require(
                    use.prevCode()?.text != "." && use.nextCode()?.node?.elementType == T.ARGUMENTS
                ) {
                    "Only unqualified direct calls can be inlined"
                }
                refs += use
            }
        }
        return refs
    }

    fun introduceParameter(file: PsiFile, range: TextRange, name: String) =
        parameterChanges(file, range, name).getValue(file)

    fun parameterChanges(file: PsiFile, range: TextRange, name: String): Map<PsiFile, List<Edit>> {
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
        val fn =
            requireNotNull(
                file.names().lastOrNull {
                    it.kind == "fn" && it.body()?.textRange?.contains(range) == true
                }
            ) {
                "Select a literal in a function body"
            }
        val rows = Migration.parameters(fn) + Parameter(null, name, infer(value), value)
        val changes = Migration.signature(fn, rows).toMutableMap()
        changes[file] = changes.getValue(file) + Edit(range, name)
        return changes
    }

    fun inlineFunction(fn: NameNode) = inlineChanges(fn).getValue(fn.containingFile)

    fun inlineChanges(fn: NameNode): Map<PsiFile, List<Edit>> {
        val refs = calls(fn)
        require(refs.isNotEmpty()) { "No direct calls were found" }
        val parameters =
            fn.parent.lastChild.text
                .drop(1)
                .dropLast(1)
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        val names = parameters.map { it.substringBefore(':').trim() }
        val arrow = fn.parent.nextCode()
        val type = arrow?.nextCode()
        val block = type?.nextCode()
        require(
            arrow?.text == "->" &&
                type != null &&
                type.text in numbers &&
                parameters.all {
                    it.substringAfter(':', "").trim() == type.text &&
                        valid(it.substringBefore(':').trim())
                } &&
                block != null &&
                block.node.elementType == T.BLOCK
        ) {
            "Use matching numeric parameter and result types without effects"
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
        val changes = linkedMapOf(file to mutableListOf(Edit(Structure.range(fn), "")))
        for (ref in refs) {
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
            changes
                .getOrPut(ref.containingFile) { mutableListOf() }
                .add(Edit(TextRange(ref.textOffset, args.textRange.endOffset), "(" + body + ")"))
        }
        return changes
    }

    fun extract(
        file: PsiFile,
        range: TextRange,
        name: String,
        function: Boolean,
        constant: Boolean,
    ): List<Edit> {
        if (function && range.substring(file.text).trim().contains('\n'))
            return StatementExtraction.extract(file, range, name)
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
        if (function)
            CallExtraction.extract(file, range, name, insertion)?.let {
                return it
            }
        val params = linkedMapOf<String, String>()
        if (!literal.matches(value)) {
            require(function && value.matches(Regex("""\w+(?:\s*[+*\/-]\s*\w+)*"""))) {
                "Use a literal or a simple arithmetic expression"
            }
            for (use in file.names().filter { range.contains(it.textRange) }) {
                val decl = use.target()
                val marker = (if (decl?.kind == "let") decl.parent else decl)?.nextCode()
                val type = decl?.let { MemberTypes.binding(it, VisibleNames(use)) }
                require(
                    decl?.kind in listOf("let", "parameter") &&
                        marker?.text in setOf(":", "=") &&
                        type in numbers
                ) {
                    "Give captured parameters and locals explicit numeric types"
                }
                params[use.name] = requireNotNull(type)
            }
        }
        require(params.values.distinct().size <= 1) {
            "Choose an expression with matching numeric types"
        }
        val type =
            if (literal.matches(value)) infer(value) else params.values.firstOrNull() ?: "u64"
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
        val parameters = Migration.parameters(decl).associateBy { it.name }
        val changes = Migration.signature(decl, order.map { requireNotNull(parameters[it]) })
        require(parameters.keys == order.toSet() && changes.keys.all { it == decl.containingFile })
        return changes[decl.containingFile].orEmpty()
    }
}

class Refactorings : RefactoringSupportProvider() {
    override fun isSafeDeleteAvailable(element: PsiElement) =
        element is NameNode && (element.safeRemoval() != null || deletableRange(element) != null)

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
            if (operation == "Introduce Parameter")
                review(operation, Transform.parameterChanges(file, range, name))
            else if (operation == "Introduce Variable" || operation == "Extract Function") {
                val function = operation == "Extract Function"
                var edits = file.extractionPlan(range, name, function)
                if (!function) {
                    val all = file.extractionPlan(range, name, false, true)
                    if (
                        all.size > edits.size &&
                            Messages.showYesNoDialog(
                                project,
                                "Replace all ${all.size-1} equivalent occurrences in this block?",
                                operation,
                                "Replace All",
                                "Selected Only",
                                Messages.getQuestionIcon(),
                            ) == Messages.YES
                    )
                        edits = all
                }
                preview(file, operation, edits)
            } else
                preview(
                    file,
                    operation,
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
            val dialog = SignatureEditor(fn)
            if (dialog.showAndGet())
                review("Change Signature", Migration.signature(fn, dialog.parameters()))
        }
}

class Inline : InlineActionHandler() {
    override fun isEnabledForLanguage(language: com.intellij.lang.Language) = language == Blood

    override fun canInlineElement(element: PsiElement) =
        element.language == Blood && element.target()?.kind in listOf("let", "fn")

    override fun inlineElement(project: Project, editor: Editor?, element: PsiElement) =
        guarded(project) {
            val n = element.target() ?: return@guarded
            if (n.kind == "fn") review("Inline Function", Transform.inlineChanges(n))
            else preview(n.containingFile, "Inline Variable", Transform.inline(n))
        }
}

private val bindingWord = Regex("""\w+""")

/**
 * Keep the conservative whole-word check, including references inside comments and strings. Only
 * retain offsets of candidate bindings, never the source or every word in it.
 */
private fun PsiFile.uniqueBindings(): Map<String, Int> =
    CachedValuesManager.getCachedValue(this) {
        val candidates = HashMap<String, Int>()
        for ((name, declarations) in declarationsByName()) {
            ProgressManager.checkCanceled()
            val binding = declarations.singleOrNull() ?: continue
            if (binding.kind == "let" && bindingWord.matches(name))
                candidates[name] = binding.textOffset
        }
        val matcher = bindingWord.toPattern().matcher(viewProvider.contents)
        while (candidates.isNotEmpty() && matcher.find()) {
            ProgressManager.checkCanceled()
            val name = matcher.group()
            val offset = candidates[name] ?: continue
            if (offset != matcher.start()) candidates.remove(name)
        }
        CachedValueProvider.Result.create(candidates, this)
    }

fun deletableRange(decl: NameNode): TextRange? {
    if (decl.kind != "let") return Structure.canDelete(decl)
    val file = decl.containingFile
    val text = file.viewProvider.contents
    val offset = decl.textOffset
    val start = BloodRefactorText.lineStart(text, offset)
    val end = BloodRefactorText.lineEnd(text, offset)
    val line = text.substring(start, end)
    val name = decl.name
    if (
        line.substringBefore('=').trim() != "let " + name ||
            !literal.matches(line.substringAfter('=', "").trim().removeSuffix(";"))
    )
        return null
    if (bindingWord.matches(name)) {
        if (file.uniqueBindings()[name] != offset) return null
    } else {
        // Raw identifiers such as r#if span more than one word.
        val occurrences = Regex("\\b" + Regex.escape(name) + "\\b").findAll(text)
        if (occurrences.singleOrNull() == null) return null
    }
    return TextRange(start, (end + 1).coerceAtMost(text.length))
}

class Rename : com.intellij.refactoring.rename.RenamePsiElementProcessor() {
    override fun canProcessElement(element: PsiElement) = element is NameNode

    override fun substituteElementToRename(element: PsiElement, editor: Editor?) = element.target()

    override fun prepareRenaming(
        element: PsiElement,
        newName: String,
        allRenames: MutableMap<PsiElement, String>,
    ) {
        val n = element as? NameNode ?: return
        for (other in n.operationGroup()) if (other != n) allRenames[other] = newName
    }

    override fun findExistingNameConflicts(
        element: PsiElement,
        newName: String,
        conflicts: com.intellij.util.containers.MultiMap<PsiElement, String>,
    ) {
        if (!valid(newName)) conflicts.putValue(element, "Invalid Blood identifier")
        val n = element as? NameNode ?: return
        n.semanticConflicts(newName, conflicts)
        if (n.isLocal && n.semanticDeclaration() != null) return
        val existing =
            when {
                n.ownerBlock() != null && !n.isLocal ->
                    (n.operationGroup() + n).distinct().flatMap { member ->
                        member.containingFile.names().filter {
                            it.ownerBlock() == member.ownerBlock()
                        }
                    }
                n.isLocal -> n.containingFile.names()
                else -> DeclarationIndex.named(n.project, newName)
            }
        existing
            .filter {
                it != n &&
                    it.kind != null &&
                    it.name == newName &&
                    (n.isLocal ||
                        n.ownerBlock() != null ||
                        it.containingFile.ns(it.textOffset) == n.containingFile.ns(n.textOffset))
            }
            .forEach {
                conflicts.putValue(it, "The name '$newName' is already declared")
            }
    }
}

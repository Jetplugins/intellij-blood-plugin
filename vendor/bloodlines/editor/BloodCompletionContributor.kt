// Modified by JetPlugins for Blood Pro, IntelliJ Platform 252 and shared document PSI.
// Copyright 2026 Stanislav Yurin, AI Security Engineering LLC d/b/a Skanavi
// SPDX-License-Identifier: Apache-2.0

package dev.jetplugins.blood.engine.editor

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.completion.util.ParenthesesInsertHandler
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.icons.AllIcons
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.elementType
import dev.jetplugins.blood.NamespaceIndex
import dev.jetplugins.blood.engine.BloodTypes as T
import dev.jetplugins.blood.engine.psi.BloodFile
import dev.jetplugins.blood.engine.psi.BloodNamedElementImpl
import dev.jetplugins.blood.engine.psi.BloodReferenceExprImpl
import dev.jetplugins.blood.engine.resolve.BloodProjectIndex
import dev.jetplugins.blood.engine.semantics.BloodPsiNav
import dev.jetplugins.blood.engine.semantics.BloodReceiver
import dev.jetplugins.blood.engine.semantics.BloodSemanticSession
import dev.jetplugins.blood.engine.semantics.BloodType

/**
 * Code completion backed by the plugin's own semantic model.
 *
 * Local declarations are also available while the project is indexing.
 */
class BloodCompletionContributor : CompletionContributor(), DumbAware {

    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val leaf = parameters.position.containingFile.viewProvider.getPsi(dev.jetplugins.blood.engine.BloodLanguage)?.findElementAt(parameters.offset) ?: return
        if (leaf.elementType !== T.IDENTIFIER || leaf.containingFile !is BloodFile) return
        BloodCompletion(parameters, leaf, result).run()
    }
}

private class BloodCompletion(
    parameters: CompletionParameters,
    private val leaf: PsiElement,
    private val result: CompletionResultSet,
) {
    private val file = leaf.containingFile as BloodFile
    private val originalFile: PsiFile = parameters.originalFile.viewProvider.getPsi(dev.jetplugins.blood.engine.BloodLanguage) ?: parameters.originalFile
    private val session: BloodSemanticSession = BloodSemanticSession(file, BloodProjectIndex.forProject(file.project))
    private val offset = leaf.textRange.startOffset
    private val namespace = session.model.namespaceAt(offset)
    private val position = BloodCompletionPosition.of(leaf)
    private val autoPopup = parameters.isAutoPopup
    private val added = HashSet<String>()

    fun run() {
        when (val position = position) {
            BloodCompletionPosition.None -> {}
            is BloodCompletionPosition.Keywords -> addKeywords(position.words)
            is BloodCompletionPosition.AfterDot -> addMembers(position)
            is BloodCompletionPosition.LeadingDot -> addExpectedVariants(position)
            is BloodCompletionPosition.FieldLabel -> addFieldLabels(position)
            BloodCompletionPosition.ShortHole -> {
                addLocals { it.kind !== T.TYPE_PARAM }
                addNamespaceDeclarations { it === T.CONST_DECL }
            }
            is BloodCompletionPosition.Type -> {
                addLocals { it.kind === T.TYPE_PARAM }
                addNamespaceDeclarations { it in T.TYPE_LIKE_KINDS }
                addNamespaceSegments("")
                addBuiltins(BloodVocabulary.BUILTIN_TYPES)
                addKeywords(position.words)
            }
            is BloodCompletionPosition.Expression -> {
                addLocals { true }
                addNamespaceDeclarations { true }
                addNamespaceSegments("")
                addBuiltins(BloodVocabulary.PRELUDE_TYPES)
                addKeywords(position.words)
            }
        }
    }

    // ------------------------------------------------------------------
    // Names in scope
    // ------------------------------------------------------------------

    private fun addLocals(filter: (BloodNamedElementImpl) -> Boolean) {
        val owner = generateSequence(leaf.parent) { it.parent }
            .firstOrNull { it.parent is PsiFile } ?: return
        val names = SyntaxTraverser.psiTraverser(owner).filter(BloodNamedElementImpl::class.java)
            .filter { it.isLocalBinding }
            .mapNotNull { it.semanticName }
            .toSet()
        for (name in names) {
            val binding = session.model.resolveLocal(name, offset)?.element ?: continue
            // The name being typed right now is itself parsed as a binder in some patterns.
            if (binding.textRange.contains(offset) || !filter(binding)) continue
            add(binding, LOCAL_PRIORITY)
        }
    }

    private fun addNamespaceDeclarations(
        path: String = namespace,
        qualified: Boolean = false,
        filter: (IElementType) -> Boolean,
    ) {
        val matcher = result.prefixMatcher
        for (decl in session.model.topLevel) {
            if (decl.namespace != path || decl.ownerSegments.isNotEmpty() || !filter(decl.kind)) continue
            val id = decl.element.nameIdentifier ?: continue
            if (id !== leaf && matcher.prefixMatches(id.text)) add(decl.element, NAMESPACE_PRIORITY)
        }
        if (session.snapshot == null) return
        val project = file.project
        val suggestions = ArrayList<LookupElement>()
        sources@ for ((source, entries) in NamespaceIndex.entries(project, path)) {
            if (source == originalFile.virtualFile || source == file.virtualFile) continue
            for (entry in entries) {
                ProgressManager.checkCanceled()
                if ((qualified && entry.isPrivate) || !filter(entry.kind) || entry.name in added) continue
                if (!matcher.prefixMatches(entry.name)) continue
                // The automatic popup displays 500 items on platform 252. Once the user
                // starts typing, match against the whole namespace again.
                if (autoPopup && matcher.prefix.isEmpty() && suggestions.size >= POPUP_SIZE) {
                    result.restartCompletionOnAnyPrefixChange()
                    break@sources
                }
                var builder = LookupElementBuilder.create(NamespaceIndex.Item(source, entry), entry.name)
                    .withIcon(BloodDeclarationPresentation.icon(entry.kind))
                if (entry.type.isNotEmpty()) builder = builder.withTypeText(entry.type)
                if (entry.kind === T.FN_DECL) {
                    val insert = if (entry.hasArguments) ParenthesesInsertHandler.WITH_PARAMETERS else ParenthesesInsertHandler.NO_PARAMETERS
                    builder = builder.withTailText(entry.parameters).withInsertHandler(insert)
                }
                added.add(entry.name)
                suggestions.add(PrioritizedLookupElement.withPriority(builder, NAMESPACE_PRIORITY))
            }
        }
        result.addAllElements(suggestions)
    }

    /** Next segments of the namespaces that start with [prefix] (`""` for the first segments). */
    private fun addNamespaceSegments(prefix: String) {
        val indexed = session.snapshot?.let { NamespaceIndex.namespaces(file.project).asSequence() }.orEmpty()
        val namespaces = session.model.topLevel.asSequence().map { it.namespace } + indexed
        for (name in namespaces) {
            val rest = when {
                prefix.isEmpty() -> name
                name.startsWith("$prefix.") -> name.substring(prefix.length + 1)
                else -> ""
            }
            val segment = rest.substringBefore('.')
            if (segment.isNotEmpty()) {
                add(segment, LookupElementBuilder.create(segment).withIcon(AllIcons.Nodes.Package), NAMESPACE_SEGMENT_PRIORITY)
            }
        }
    }

    // ------------------------------------------------------------------
    // Members
    // ------------------------------------------------------------------

    private fun addMembers(position: BloodCompletionPosition.AfterDot) {
        val receiver = receiverBefore(position.dot, file, session)
            // The edited copy repeats the original file's declarations, which can
            // make a member of the same file ambiguous. The original has no such twin.
            ?: originalFile.findElementAt(position.dot.textRange.startOffset)
                ?.takeIf { it.elementType === T.DOT && originalFile is BloodFile }
                ?.let { receiverBefore(it, originalFile as BloodFile, BloodSemanticSession(originalFile, session.snapshot)) }
        val members = BloodMemberCandidates(session, originalFile)
        if (receiver != null) {
            for (member in members.of(receiver)) {
                if (position.typesOnly && member.element?.kind !in T.TYPE_LIKE_KINDS) continue
                if (member.element != null) {
                    add(member.element, MEMBER_PRIORITY, member.viaValue)
                } else {
                    val builder = LookupElementBuilder.create(member.name).withIcon(AllIcons.Nodes.Method)
                    val insert = if (member.isVariant && member.name == "None") null else ParenthesesInsertHandler.WITH_PARAMETERS
                    add(member.name, builder.withInsertHandler(insert), MEMBER_PRIORITY)
                }
            }
            return
        }
        val path = qualifierPath(position.dot) ?: return
        addNamespaceSegments(path)
        addNamespaceDeclarations(path, qualified = true) { !position.typesOnly || it in T.TYPE_LIKE_KINDS }
    }

    private fun receiverBefore(dot: PsiElement, inFile: BloodFile, inSession: BloodSemanticSession): BloodReceiver? {
        inSession.inference.inferReceiverBeforeDot(dot)?.takeIf(::isKnown)?.let { return it }
        // Type positions and patterns keep dotted names flat, without an expression node.
        val reference = BloodPsiNav.prevSignificant(dot) as? BloodReferenceExprImpl ?: return null
        val target = reference.reference.resolve() as? BloodNamedElementImpl ?: return null
        val receiver = when {
            target.kind in T.TYPE_LIKE_KINDS -> BloodReceiver.TypeQualifier(BloodType.Resolved(target))
            target.isLocalBinding -> inSession.inference.receiverForLocal(target)
            else -> return null
        }
        return receiver.takeIf { target.containingFile === inFile || isKnown(it) }
    }

    private fun isKnown(receiver: BloodReceiver): Boolean = when (receiver) {
        is BloodReceiver.Value -> receiver.type != BloodType.Unknown
        is BloodReceiver.TypeQualifier -> receiver.type != BloodType.Unknown
        else -> true
    }

    /** `shop.cart` for the caret in `shop.cart.`, when only names precede the dot. */
    private fun qualifierPath(dot: PsiElement): String? {
        val segments = ArrayList<String>()
        var currentDot = dot
        while (true) {
            val segment = BloodPsiNav.prevSignificant(currentDot) as? BloodReferenceExprImpl ?: return null
            segments.add(0, segment.identifierText)
            val previous = BloodPsiNav.prevSignificant(segment)
            if (previous?.elementType !== T.DOT) return segments.joinToString(".")
            currentDot = previous
        }
    }

    private fun addExpectedVariants(position: BloodCompletionPosition.LeadingDot) {
        val members = BloodMemberCandidates(session, originalFile)
        for (type in session.inference.inferExpectedTypesAt(position.anchor)) {
            for (variant in members.variantsOf(session.members.normalizeAliasType(type))) {
                if (variant.element != null) {
                    add(variant.element, MEMBER_PRIORITY)
                } else {
                    val insert = if (variant.name == "None") null else ParenthesesInsertHandler.WITH_PARAMETERS
                    add(
                        variant.name,
                        LookupElementBuilder.create(variant.name).withIcon(AllIcons.Nodes.Constant).withInsertHandler(insert),
                        MEMBER_PRIORITY,
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Struct literal and pattern field labels
    // ------------------------------------------------------------------

    private fun addFieldLabels(position: BloodCompletionPosition.FieldLabel) {
        val owner = when {
            position.owner is BloodReferenceExprImpl -> position.owner.reference.resolve() as? BloodNamedElementImpl
            else -> (session.inference.ownerTypeAt(leaf) as? BloodType.Resolved)?.decl
        } ?: return
        // A label may be written through an alias of the struct.
        val declaration = (session.members.normalizeAliasType(BloodType.Resolved(owner)) as? BloodType.Resolved)?.decl ?: return
        for (field in declaration.fields) {
            val name = field.semanticName ?: continue
            if (name in position.present) continue
            add(field, MEMBER_PRIORITY, insertHandler = if (position.inPattern) null else FIELD_LABEL_INSERT_HANDLER)
        }
    }

    // ------------------------------------------------------------------
    // Lookup elements
    // ------------------------------------------------------------------

    private fun addKeywords(words: Collection<String>) {
        for (word in words) {
            val builder = LookupElementBuilder.create(word).bold()
            add(word, if (word in BloodVocabulary.STANDALONE_WORDS) builder else builder.withInsertHandler(SPACE_INSERT_HANDLER), KEYWORD_PRIORITY)
        }
    }

    private fun addBuiltins(names: Collection<String>) {
        for (name in names) {
            add(name, LookupElementBuilder.create(name).withIcon(AllIcons.Nodes.Type).withTypeText("built-in"), BUILTIN_PRIORITY)
        }
    }

    private fun add(
        element: BloodNamedElementImpl,
        priority: Double,
        viaValue: Boolean = false,
        insertHandler: InsertHandler<LookupElement>? = insertHandlerFor(element, viaValue),
    ) {
        // The source spelling keeps the `r#` a keyword-like name needs.
        val name = element.nameIdentifier?.text ?: return
        val callable = element.kind === T.FN_DECL || element.kind === T.OP_DECL
        val type = if (callable) element.returnTypeText else element.typeText
        var builder = LookupElementBuilder.create(element, name)
            .withIcon(BloodDeclarationPresentation.icon(element.kind))
            .withInsertHandler(insertHandler)
        if (type != null) builder = builder.withTypeText(BloodDeclarationPresentation.oneLine(type))
        if (callable) builder = builder.withTailText(BloodDeclarationPresentation.parametersText(element))
        add(name, builder, priority)
    }

    private fun insertHandlerFor(element: BloodNamedElementImpl, viaValue: Boolean): InsertHandler<LookupElement>? =
        when (element.kind) {
            T.FN_DECL, T.OP_DECL -> {
                // Type positions never call; `value.method()` passes the receiver itself.
                val parameters = BloodPsiNav.directChildrenOfType(element, T.PARAM_LIST).firstOrNull()
                    ?.let { BloodPsiNav.directChildrenOfType(it, T.PARAM).size } ?: 0
                val written = if (viaValue) parameters - 1 else parameters
                if (written > 0) ParenthesesInsertHandler.WITH_PARAMETERS else ParenthesesInsertHandler.NO_PARAMETERS
            }
            // A variant with one payload field takes it positionally; more fields keep their braces.
            T.VARIANT_DECL -> when (element.variantFieldCount) {
                0 -> null
                else -> if (element.fields.size > 1) BRACES_INSERT_HANDLER else ParenthesesInsertHandler.WITH_PARAMETERS
            }
            else -> null
        }

    private fun add(name: String, builder: LookupElementBuilder, priority: Double) {
        if (added.add(name)) result.addElement(PrioritizedLookupElement.withPriority(builder, priority))
    }

    private companion object {
        const val POPUP_SIZE = 500
        const val MEMBER_PRIORITY = 100.0
        const val LOCAL_PRIORITY = 90.0
        const val NAMESPACE_PRIORITY = 50.0
        const val KEYWORD_PRIORITY = 20.0
        const val NAMESPACE_SEGMENT_PRIORITY = 10.0
        const val BUILTIN_PRIORITY = 5.0

        val SPACE_INSERT_HANDLER = InsertHandler<LookupElement> { context, _ ->
            insertAfter(context, " ", 1)
        }

        val FIELD_LABEL_INSERT_HANDLER = InsertHandler<LookupElement> { context, _ ->
            val text = context.document.charsSequence
            var next = context.tailOffset
            while (next < text.length && text[next] == ' ') next++
            if (next >= text.length || text[next] != ':') insertAfter(context, ": ", 2)
        }

        val BRACES_INSERT_HANDLER = InsertHandler<LookupElement> { context, _ ->
            val text = context.document.charsSequence
            var next = context.tailOffset
            while (next < text.length && text[next] == ' ') next++
            if (next >= text.length || text[next] != '{') insertAfter(context, " {  }", 3)
        }

        private fun insertAfter(
            context: InsertionContext,
            text: String,
            caretShift: Int,
        ) {
            val tail = context.tailOffset
            val document = context.document
            if (text != " " || tail >= document.textLength || document.charsSequence[tail] != ' ') {
                document.insertString(tail, text)
            }
            context.editor.caretModel.moveToOffset(tail + caretShift)
        }
    }
}

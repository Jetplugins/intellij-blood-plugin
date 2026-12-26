package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.containers.MultiMap
import dev.jetplugins.blood.engine.BloodTypes as E
import dev.jetplugins.blood.engine.psi.BloodNamedElementImpl as Decl
import dev.jetplugins.blood.engine.psi.BloodReferenceExprImpl as Ref
import dev.jetplugins.blood.engine.refactoring.*
import dev.jetplugins.blood.engine.refactoring.delete.BloodSafeDeleteProcessor
import dev.jetplugins.blood.engine.refactoring.extract.*
import dev.jetplugins.blood.engine.semantics.BloodSemantics

internal fun PsiFile.referenceAt(offset: Int): Ref? =
    PsiTreeUtil.getParentOfType(
        expressions()?.node?.findLeafElementAt(offset)?.psi,
        Ref::class.java,
        false,
    )

internal fun NameNode.semanticDeclaration(): Decl? =
    PsiTreeUtil.getParentOfType(
            containingFile.expressions()?.node?.findLeafElementAt(textOffset)?.psi,
            Decl::class.java,
            false,
        )
        ?.takeIf { it.nameIdentifier?.textOffset == textOffset }

internal fun PsiFile.expressionTarget(offset: Int): NameNode? {
    val target = referenceAt(offset)?.reference?.resolve() as? Decl ?: return null
    val operation =
        if (target.kind === E.OP_DECL) BloodOperationContracts.familyOf(target).declaration
        else null
    val id = (operation ?: target).nameIdentifier ?: return null
    val source = id.containingFile.viewProvider.getPsi(Blood) ?: return null
    return source.findElementAt(id.textOffset)?.parent as? NameNode
}

internal fun NameNode.inferredAtUse(): String? {
    val type =
        containingFile.referenceAt(textOffset)?.let(BloodSemantics::inferTypeAt)
            ?: semanticDeclaration()
                ?.takeIf { it.isLocalBinding }
                ?.let(BloodSemantics::inferBindingType)
    return type?.displayName()?.takeUnless { it == "?" }
}

internal fun NameNode.semanticConflicts(newName: String, conflicts: MultiMap<PsiElement, String>) {
    val decl = semanticDeclaration() ?: return
    val family =
        if (decl.kind === E.OP_DECL) BloodOperationContracts.familyOf(decl).all else listOf(decl)
    BloodRenameConflicts(decl, newName, family.toSet(), conflicts).collect()
}

internal fun NameNode.safeRemoval(): List<Edit>? {
    if (
        kind !in listOf("parameter", "field") &&
            !(kind == "fn" && parent.children.filterIsInstance<NameNode>().size > 1)
    )
        return null
    val target = semanticDeclaration() ?: return null
    val analysis = BloodSafeDeleteProcessor(project).analyze(target)
    if (!analysis.isSafe) return null
    return analysis.plan?.map { Edit(it.range, it.replacement) }
}

internal fun PsiFile.extractionPlan(
    selection: TextRange,
    name: String,
    function: Boolean,
    replaceAll: Boolean = false,
): List<Edit> {
    val tree = requireNotNull(expressions()) { "Select code in a Blood source file" }
    val edits =
        if (function) BloodExtractFunctionProcessor(project).proposal(tree, selection, name)
        else BloodExtractVariableProcessor(project).proposal(tree, selection, name, replaceAll)
    return edits.map {
        Edit(
            it.range,
            it.replacement,
            function && (it.replacement.contains("needs ") || it.replacement.contains("fails ")),
        )
    }
}

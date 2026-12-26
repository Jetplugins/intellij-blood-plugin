// Modified by JetPlugins for Blood Pro, IntelliJ Platform 252 and shared document PSI.
// Copyright 2026 Stanislav Yurin, AI Security Engineering LLC d/b/a Skanavi
// SPDX-License-Identifier: Apache-2.0

package dev.jetplugins.blood.engine.refactoring

import com.intellij.psi.PsiElement
import com.intellij.psi.impl.source.resolve.reference.impl.PsiMultiReference
import com.intellij.psi.util.PsiTreeUtil
import dev.jetplugins.blood.engine.BloodTypes as T
import dev.jetplugins.blood.engine.psi.BloodFile
import dev.jetplugins.blood.engine.psi.BloodNamedElementImpl
import dev.jetplugins.blood.engine.refactoring.extract.BloodExpressions
import dev.jetplugins.blood.engine.refactoring.extract.BloodRefactorText
import dev.jetplugins.blood.engine.resolve.BloodFieldReference
import dev.jetplugins.blood.engine.semantics.BloodType
import dev.jetplugins.blood.engine.semantics.asValueType

/**
 * Member accesses and field labels that are spelled like a declaration but do
 * not resolve, because the type they belong to could not be inferred. They may
 * be usages that a reference search cannot see.
 */
internal object BloodUnresolvedMembers {

    /** Unresolved name leaves in the project that may refer to [member]; empty for free declarations and locals. */
    fun of(member: BloodNamedElementImpl): List<PsiElement> {
        if (!member.isMemberDeclaration && !member.isCompanion) return emptyList()
        val name = member.semanticName ?: return emptyList()
        return BloodOperationContracts.bloodFiles(member).filter { it.text.contains(name) }.flatMap { file ->
            val expressions = BloodExpressions(file)
            PsiTreeUtil.collectElements(file) { it.node.elementType === T.IDENTIFIER && T.semanticName(it.text) == name }
                .filter { leaf ->
                    !PsiTreeUtil.isAncestor(member, leaf, false) && !BloodRefactorText.isInsideDeclarationName(leaf, file) &&
                        mayName(expressions, leaf, member) && !resolves(file, leaf)
                }
        }
    }

    /** A shorthand field (`P { x }`) also refers to a local; only its field reference counts here. */
    private fun resolves(file: BloodFile, leaf: PsiElement): Boolean {
        val found = file.findReferenceAt(leaf.textRange.startOffset) ?: return false
        val references = (found as? PsiMultiReference)?.references?.toList() ?: listOf(found)
        return (references.firstOrNull { it is BloodFieldReference } ?: references.first()).resolve() != null
    }

    private fun mayName(expressions: BloodExpressions, leaf: PsiElement, member: BloodNamedElementImpl): Boolean {
        val previous = BloodRefactorText.prevSignificantLeaf(leaf)
        if (previous?.node?.elementType === T.DOT) return member.isCompanion || !hasBuiltinReceiver(expressions, previous)
        if (!member.isField || !isInsideStructLiteral(leaf)) return false
        return BloodRefactorText.nextSignificantLeaf(leaf)?.node?.elementType in setOf(T.COLON, T.COMMA, T.RBRACE)
    }

    /** `v.len()` on a `Vec` is never a member declared in the project. */
    private fun hasBuiltinReceiver(expressions: BloodExpressions, dot: PsiElement): Boolean {
        val type = expressions.session.inference.inferReceiverBeforeDot(dot)?.asValueType()
        return type is BloodType.Builtin || type is BloodType.Slice || type is BloodType.Array
    }

    private fun isInsideStructLiteral(leaf: PsiElement): Boolean {
        val container = generateSequence(leaf.parent) { it.parent }
            .firstOrNull { it.node?.elementType in setOf(T.STRUCT_LITERAL, T.BLOCK, T.FIELD_LIST, T.VARIANT_LIST, T.FILE) }
        return container?.node?.elementType === T.STRUCT_LITERAL
    }
}

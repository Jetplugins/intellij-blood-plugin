package dev.jetplugins.blood

import com.intellij.lang.parameterInfo.*
import com.intellij.psi.*
import dev.jetplugins.blood.generated.BloodTypes as T

class ParameterHints : ParameterInfoHandler<PsiElement, List<String>> {
    private fun arguments(context: ParameterInfoContext): PsiElement? {
        val leaf = context.file.findElementAt((context.offset - 1).coerceAtLeast(0))
        return generateSequence(leaf) { it.parent }
            .firstOrNull {
                it.node?.elementType == T.ARGUMENTS &&
                    it.parent?.node?.elementType != T.FUNCTION &&
                    it.prevCode() is NameNode &&
                    (it.lastChild?.node?.elementType != T.RP ||
                        context.offset < it.textRange.endOffset)
            }
    }

    internal fun hints(group: PsiElement): List<String>? {
        val callee = group.prevCode() as? NameNode ?: return null
        val target = callee.reference?.resolve()
        val signature =
            when (target) {
                is NameNode ->
                    if (target.kind == "fn") target.parent.lastChild.text else return null
                is LibrarySymbol -> target.entry.signature.substringAfter('(', "").let { "(" + it }
                else -> return null
            }
        if (!signature.startsWith("(")) return null
        val parts = mutableListOf<String>()
        var start = 1
        var depth = 0
        for (i in 1 until signature.length) {
            val c = signature[i]
            if ((c == ',' || c == ')') && depth == 0) {
                val arg = signature.substring(start, i).trim()
                if (arg.isNotBlank()) parts.add(arg)
                if (c == ')') break
                start = i + 1
            } else if (c in "(<[{") depth++
            else if (c in ")]}" || c == '>' && signature[i - 1] != '-') depth--
        }
        val path = qualifier(callee)
        val implicit =
            path.isNotBlank() &&
                ScopeResolver.visible(callee).any {
                    it.name == path.substringBefore(".") && it.isLocal
                }
        return if (implicit) parts.drop(1) else parts
    }

    override fun findElementForParameterInfo(context: CreateParameterInfoContext): PsiElement? {
        val group = arguments(context) ?: return null
        val labels = hints(group) ?: return null
        context.itemsToShow = arrayOf<Any>(labels)
        return group
    }

    override fun showParameterInfo(element: PsiElement, context: CreateParameterInfoContext) {
        context.showHint(element, element.textOffset, this)
    }

    override fun findElementForUpdatingParameterInfo(context: UpdateParameterInfoContext) =
        arguments(context)

    internal fun index(group: PsiElement, offset: Int) =
        generateSequence(group.firstChild) { it.nextSibling }
            .takeWhile { it.textOffset < offset }
            .count { it.node.elementType == T.COMMA }

    override fun updateParameterInfo(element: PsiElement, context: UpdateParameterInfoContext) {
        if (context.parameterOwner != element) {
            context.removeHint()
            return
        }
        context.setCurrentParameter(index(element, context.offset))
    }

    override fun updateUI(parameters: List<String>, context: ParameterInfoUIContext) {
        val index = context.currentParameterIndex
        val text = parameters.joinToString().ifBlank { "No parameters" }
        val start =
            if (index in parameters.indices) parameters.take(index).sumOf { it.length + 2 } else -1
        val end = if (start < 0) -1 else start + parameters[index].length
        context.setupUIComponentPresentation(
            text,
            start,
            end,
            false,
            false,
            false,
            context.defaultParameterColor,
        )
    }
}

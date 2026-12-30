package dev.jetplugins.blood

import com.intellij.codeInspection.*
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import dev.jetplugins.blood.generated.BloodTypes as T

internal fun literalBounds(predicate: String): LongRange? {
    var low = Long.MIN_VALUE
    var high = Long.MAX_VALUE
    for (part in predicate.split("&&")) {
        val (op, raw) =
            Regex("""self\s*(<=|>=|<|>)\s*(-?\d+)""").matchEntire(part.trim())?.destructured
                ?: return null
        val n = raw.toLongOrNull() ?: return null
        when (op) {
            ">=" -> low = maxOf(low, n)
            ">" -> if (n == Long.MAX_VALUE) return null else low = maxOf(low, n + 1)
            "<=" -> high = minOf(high, n)
            "<" -> if (n == Long.MIN_VALUE) return null else high = minOf(high, n - 1)
        }
    }
    return (low..high).takeUnless { it.isEmpty() }
}

class RangeInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        val file = holder.file
        if (!file.textContains('>') && !file.textContains('<'))
            return PsiElementVisitor.EMPTY_VISITOR
        val rules = constraints(file.text).mapValues { literalBounds(it.value) }
        if (rules.isEmpty()) return PsiElementVisitor.EMPTY_VISITOR
        val hints = ParameterHints()
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (
                    element.node?.elementType != T.NUMBER ||
                        element.parent.node.elementType != T.ARGUMENTS
                )
                    return
                val n = element.text.toLongOrNull() ?: return
                if (
                    element.prevCode()?.text !in listOf("(", ",") ||
                        element.nextCode()?.text !in listOf(",", ")")
                )
                    return
                val group = element.parent
                val index =
                    generateSequence(element.prevSibling) { it.prevSibling }
                        .count { it.text == "," }
                val param = hints.hints(group)?.getOrNull(index) ?: return
                val type = param.substringAfter(':', "").substringBefore('=').trim()
                val range = rules[type] ?: return
                val decl = (group.prevCode() as? NameNode)?.target() ?: return
                if (decl.containingFile != file || n in range) return
                val replacement = n.coerceIn(range)
                val description =
                    when {
                        range.first == Long.MIN_VALUE -> "at most " + range.last
                        range.last == Long.MAX_VALUE -> "at least " + range.first
                        else -> "$range"
                    }
                holder.registerProblem(
                    element,
                    "$type accepts $description",
                    NearestValue(n, replacement),
                )
            }
        }
    }
}

private class NearestValue(val old: Long, val next: Long) : LocalQuickFix {
    override fun getFamilyName() = "Use nearest valid value ($next)"

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val e = descriptor.psiElement
        if (e.text.toLongOrNull() != old) return
        PsiDocumentManager.getInstance(project)
            .getDocument(e.containingFile)
            ?.replaceString(e.textOffset, e.textRange.endOffset, next.toString())
    }
}

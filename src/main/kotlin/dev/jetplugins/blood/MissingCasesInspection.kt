package dev.jetplugins.blood

import com.intellij.codeInspection.*
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import com.intellij.psi.util.PsiTreeUtil
import dev.jetplugins.blood.engine.BloodTypes as E
import dev.jetplugins.blood.engine.psi.BloodVariantPayloadKind as Shape
import dev.jetplugins.blood.engine.semantics.*

internal fun missingArms(keyword: PsiElement): Pair<Int, List<String>>? {
    val file = keyword.containingFile
    val leaf = file.expressions()?.findElementAt(keyword.textOffset) ?: return null
    val match =
        generateSequence(leaf.parent) { it.parent }
            .firstOrNull { it.node.elementType == E.MATCH_EXPR } ?: return null
    if (
        match.textOffset != keyword.textOffset ||
            match.lastChild.text != "}" ||
            PsiTreeUtil.hasErrorElements(match)
    )
        return null
    val reference = file.referenceAt(keyword.nextCode()?.textOffset ?: return null) ?: return null
    if (keyword.nextCode()?.nextCode()?.text != "{") return null
    val type = BloodSemantics.inferTypeAt(reference) as? BloodType.Resolved ?: return null
    val arms = match.children.filter { it.node.elementType == E.MATCH_ARM }
    val covered = mutableSetOf<String>()
    for (arm in arms) {
        val pattern = uiCode(arm.text.substringBefore("=>")).trim()
        for (p in pattern.split('|')) {
            val case =
                Regex("""(?:[\w.]*\.)?(r#\w+|\w+)(?:\s*[({].*[)}])?""", RegexOption.DOT_MATCHES_ALL)
                    .matchEntire(p.trim())
                    ?.groupValues
                    ?.get(1) ?: return null
            if (case == "_" || type.decl.variants.none { it.nameIdentifier?.text == case })
                return null
            covered += case
        }
    }
    val missing =
        type.decl.variants.mapNotNull { v ->
            val name = v.nameIdentifier?.text ?: return@mapNotNull null
            if (name in covered) return@mapNotNull null
            val suffix =
                when (v.variantPayloadKind) {
                    Shape.UNIT -> ""
                    Shape.TUPLE -> List(v.variantFieldCount) { "_" }.joinToString(", ", "(", ")")
                    Shape.STRUCT -> " { .. }"
                }
            ".$name$suffix"
        }
    return match.lastChild.textOffset to missing
}

class MissingCasesInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean) =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element.firstChild != null || !element.textMatches("match")) return
                val missing = missingArms(element)?.second ?: return
                if (missing.isNotEmpty())
                    holder.registerProblem(
                        element,
                        "Missing cases " + missing.joinToString(limit = 5),
                        AddCases(),
                    )
            }
        }
}

private class AddCases : LocalQuickFix {
    override fun getFamilyName() = "Add missing match cases"

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val at = descriptor.psiElement
        val (end, arms) = missingArms(at) ?: return
        val doc = PsiDocumentManager.getInstance(project).getDocument(at.containingFile) ?: return
        val indent =
            doc.charsSequence
                .subSequence(
                    doc.getLineStartOffset(doc.getLineNumber(at.textOffset)),
                    at.textOffset,
                )
                .takeWhile { it == ' ' || it == '\t' }
        val line = doc.getLineStartOffset(doc.getLineNumber(end))
        val start = if (doc.charsSequence.subSequence(line, end).isBlank()) line else end
        doc.replaceString(
            start,
            end,
            (if (start != line) "\n" else "") +
                arms.joinToString("\n") { "$indent    $it => { /* TODO */ }" } +
                "\n" +
                indent,
        )
    }
}

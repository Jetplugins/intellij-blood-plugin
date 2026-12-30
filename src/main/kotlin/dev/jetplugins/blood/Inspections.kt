package dev.jetplugins.blood

import com.intellij.codeInspection.*
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import dev.jetplugins.blood.generated.BloodTypes as T

// Inspection visits can start in the middle of a file. Compute conflicts in source
// order once, so a repeated name in another function never requires a backward scan.
private fun PsiFile.declarationConflicts(): Set<NameNode> =
    CachedValuesManager.getCachedValue(this) {
        val conflicts = HashSet<NameNode>()
        for ((name, declarations) in declarationsByName()) {
            if (name == "_" || declarations.size < 2) continue
            val parameters = HashSet<PsiElement>()
            val types = HashSet<Pair<PsiElement?, String>>()
            val locals = HashSet<PsiElement?>()
            for (n in declarations) {
                ProgressManager.checkCanceled()
                val kind = n.kind
                if (kind == "parameter" && !parameters.add(n.parent)) conflicts.add(n)
                if (kind in typeKinds && !types.add(n.scope() to ns(n.textOffset))) conflicts.add(n)
                if (n.isLocal) {
                    val firstInScope = locals.add(n.scope())
                    if (kind == "let" && !firstInScope) conflicts.add(n)
                }
            }
        }
        CachedValueProvider.Result.create(conflicts, this)
    }

class DeclarationInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean) =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                val n = element as? NameNode ?: return
                val kind = n.kind ?: return
                if (kind != "parameter" && kind != "let" && kind !in typeKinds) return
                if (n.name == "_") return
                if (n in n.containingFile.declarationConflicts()) {
                    when (kind) {
                        "parameter" -> holder.registerProblem(n, "Duplicate parameter '${n.name}'")
                        "let" ->
                            holder.registerProblem(
                                n,
                                "Binding shadows a previous declaration",
                                ProblemHighlightType.WEAK_WARNING,
                            )
                        else -> holder.registerProblem(n, "Duplicate type '${n.name}'")
                    }
                }
                if (kind == "let") {
                    if (
                        n.parent.nextCode()?.text == "=" &&
                            n.parent.nextCode()?.nextCode()?.let { it.node.elementType == T.RB } !=
                                false
                    )
                        holder.registerProblem(n, "Expected an initializer")
                }
            }
        }
}

class SimplifyInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean) =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (
                    element.node?.elementType != T.ARGUMENTS ||
                        element.prevCode()?.text !in listOf("if", "while")
                )
                    return
                val value = element.text.removeSurrounding("(", ")").trim()
                if (value in listOf("true", "false"))
                    holder.registerProblem(element, "Unnecessary parentheses", RemoveParens())
            }
        }
}

class RemoveParens : LocalQuickFix {
    override fun getFamilyName() = "Remove unnecessary parentheses"

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val e = descriptor.psiElement
        val value = e.text.removeSurrounding("(", ")").trim()
        if (value !in listOf("true", "false")) return
        val doc = PsiDocumentManager.getInstance(project).getDocument(e.containingFile) ?: return
        val space = if (e.prevSibling is PsiWhiteSpace) "" else " "
        doc.replaceString(e.textRange.startOffset, e.textRange.endOffset, space + value)
    }
}

class ManifestInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean) =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (
                    element !is ManifestString ||
                        com.intellij.openapi.project.DumbService.isDumb(element.project)
                )
                    return
                val ref = element.reference ?: return
                val message =
                    when {
                        ref is ManifestGlob ->
                            if (ref.multiResolve(false).isEmpty()) "No matching workspace files"
                            else return
                        ref.resolve() != null -> return
                        element.prevCode()?.prevCode()?.text == "entry" ->
                            "Cannot find the package entry function"
                        else -> "Cannot find this package path"
                    }
                holder.registerProblem(element, message, ProblemHighlightType.WEAK_WARNING)
            }
        }
}

class UnusedBindingInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean) =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                val binding = element as? NameNode ?: return
                if (
                    binding.kind != "let" ||
                        binding.name.startsWith("_") ||
                        binding.ownerBlock() == null ||
                        deletableRange(binding) == null
                )
                    return
                holder.registerProblem(
                    binding,
                    "Unused binding '" + binding.name + "'",
                    ProblemHighlightType.LIKE_UNUSED_SYMBOL,
                    RemoveBinding(),
                )
            }
        }
}

class RemoveBinding : LocalQuickFix {
    override fun getFamilyName() = "Remove unused literal binding"

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val binding = descriptor.psiElement as? NameNode ?: return
        if (binding.kind == "let" && deletableRange(binding) != null) binding.delete()
    }
}

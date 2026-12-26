package dev.jetplugins.blood

import com.intellij.codeInspection.*
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import dev.jetplugins.blood.generated.BloodTypes as T

class DeclarationInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean) =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                val n = element as? NameNode ?: return
                if (n.kind == null || n.name == "_") return
                val file = n.containingFile
                val others =
                    file.names().filter {
                        it.name == n.name && it.textOffset < n.textOffset && it.kind != null
                    }
                if (n.kind == "parameter" && others.any { it.parent == n.parent })
                    holder.registerProblem(n, "Duplicate parameter '${n.name}'")
                if (
                    n.kind in typeKinds &&
                        others.any {
                            it.kind in typeKinds &&
                                it.scope() == n.scope() &&
                                file.ns(it.textOffset) == file.ns(n.textOffset)
                        }
                )
                    holder.registerProblem(n, "Duplicate type '${n.name}'")
                if (n.kind == "let") {
                    if (others.any { it.isLocal && it.scope() == n.scope() })
                        holder.registerProblem(
                            n,
                            "Binding shadows a previous declaration",
                            ProblemHighlightType.WEAK_WARNING,
                        )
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

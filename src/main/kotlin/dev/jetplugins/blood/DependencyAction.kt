package dev.jetplugins.blood

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement

class AddDependency : PsiElementBaseIntentionAction() {
    override fun getFamilyName() = "Add Blood dependency"

    override fun getText() = familyName

    override fun startInWriteAction() = false

    override fun isAvailable(project: Project, editor: Editor?, element: PsiElement): Boolean {
        val node = element.parent as? NameNode ?: return false
        if (
            node.kind != null ||
                node.nextCode()?.text != "." ||
                node.prevCode()?.text == "." ||
                node.text == "std"
        )
            return false
        val manifest = node.containingFile.virtualFile?.manifest() ?: return false
        val body =
            com.intellij.openapi.fileEditor.FileDocumentManager.getInstance()
                .getDocument(manifest)
                ?.text ?: return false
        return !Regex("""\bname\s*:\s*"${Regex.escape(node.text)}"""").containsMatchIn(body) &&
            project.libraryMembers(node.text).isNotEmpty() &&
            node.reference?.resolve() == null
    }

    override fun invoke(project: Project, editor: Editor?, element: PsiElement) {
        val context = BloodContext(project, editor, element.containingFile.virtualFile)
        context.safe { context.packages(element.text) }
    }
}

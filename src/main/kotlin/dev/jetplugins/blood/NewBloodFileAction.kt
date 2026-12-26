// Copyright (c) 2026 Mike Hartington. MIT. Adapted to Blood Pro's file type and namespace rules.
package dev.jetplugins.blood

import com.intellij.ide.actions.CreateFileFromTemplateAction
import com.intellij.ide.actions.CreateFileFromTemplateDialog
import com.intellij.ide.fileTemplates.FileTemplate
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiFile

class NewBloodFileAction :
    CreateFileFromTemplateAction("Blood File", "Create a Blood source file", BloodFileType.icon),
    DumbAware {

    override fun buildDialog(
        project: Project,
        directory: PsiDirectory,
        builder: CreateFileFromTemplateDialog.Builder,
    ) {
        builder.setTitle("New Blood File").addKind("Blood file", BloodFileType.icon, TEMPLATE)
    }

    override fun getActionName(
        directory: PsiDirectory?,
        newName: String,
        templateName: String?,
    ): String = "Create Blood File $newName"

    override fun createFileFromTemplate(
        name: String,
        template: FileTemplate,
        dir: PsiDirectory,
    ): PsiFile? =
        createFileFromTemplate(
            name,
            template,
            dir,
            null,
            true,
            mapOf("NAMESPACE" to bloodNamespace(dir.virtualFile)),
        )

    companion object {
        const val TEMPLATE = "Blood File"
    }
}

/**
 * The namespace for a new file in [directory]: its package's name, or the directory's without a
 * package.
 */
internal fun bloodNamespace(directory: VirtualFile): String {
    val manifest =
        generateSequence(directory) { it.parent }
            .firstNotNullOfOrNull { it.findChild("package.blood") }
    for (folder in
        generateSequence(directory) {
            if (it == manifest?.parent || manifest == null) null else it.parent
        }) {
        val namespaces =
            folder.children
                .asSequence()
                .filter { !it.isDirectory && it.extension == "blood" && it.length < 1048576 }
                .mapNotNull { NAMESPACE.find(VfsUtilCore.loadText(it))?.groupValues?.get(1) }
                .distinct()
                .take(2)
                .toList()
        if (namespaces.size == 1) return namespaces.single()
        if (namespaces.size > 1) break
    }
    val declared =
        manifest
            ?.takeIf { !it.isDirectory && it.length < 1048576 }
            ?.let { PACKAGE_NAME.find(VfsUtilCore.loadText(it))?.groupValues?.get(1) }
    // Package names may be dotted, like namespaces: `ui.app`. A dot in a directory name means
    // nothing.
    val parts = declared?.split('.') ?: listOf(directory.name)
    return parts.joinToString(".") { part ->
        val name = part.replace(Regex("[^A-Za-z0-9_]"), "_")
        if (name.isEmpty() || name[0].isDigit() || name in keywords) "_$name" else name
    }
}

private val PACKAGE_NAME =
    Regex("""^\s*(?:Package\s*\{\s*)?name\s*:\s*"([^"]+)"""", RegexOption.MULTILINE)

private val NAMESPACE =
    Regex("""(?m)^\s*namespace\s+((?:r#)?[A-Za-z_]\w*(?:\.(?:r#)?[A-Za-z_]\w*)*)\s*(?://.*)?$""")

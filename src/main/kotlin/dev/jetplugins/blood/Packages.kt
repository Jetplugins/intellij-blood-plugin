package dev.jetplugins.blood

import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.*
import com.intellij.openapi.project.*
import com.intellij.openapi.ui.*
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.*
import com.intellij.psi.*
import com.intellij.ui.dsl.builder.*

fun VirtualFile.manifest() =
    generateSequence(if (isDirectory) this else parent) { it.parent }
        .mapNotNull { it.findChild("package.blood") }
        .firstOrNull()

/** Manifest paths are relative to the manifest itself, even when the IDE root is higher. */
abstract class ManifestString(node: ASTNode) : ASTWrapperPsiElement(node) {
    override fun getReferences(): Array<PsiReference> =
        reference?.let { arrayOf(it) } ?: interpolations().toTypedArray()

    override fun getReference(): PsiReference? {
        val source = containingFile
        if (source.name !in listOf("package.blood", "workspace.blood") || textLength < 3)
            return null
        val key = prevCode()?.takeIf { it.text == ":" }?.prevCode()?.text
        val arrayKey = parent.prevCode()?.takeIf { it.text == ":" }?.prevCode()?.text
        if (key !in listOf("path", "entry") && arrayKey !in listOf("members", "include", "exclude"))
            return null
        val path = text.removeSurrounding("\"")
        if (path.contains('*')) return ManifestGlob(this, path, arrayKey == "members")
        return object : PsiReferenceBase<ManifestString>(this, TextRange(1, textLength - 1), true) {
            override fun resolve(): PsiElement? {
                if (key == "entry")
                    return DeclarationIndex.named(project, path.substringAfterLast('.'))
                        .singleOrNull {
                            it.kind == "fn" &&
                                it.containingFile.virtualFile.manifest() ==
                                    source.virtualFile.manifest() &&
                                it.containingFile.ns(it.textOffset) + "." + it.name == path
                        }
                val file = source.virtualFile?.parent?.findFileByRelativePath(path) ?: return null
                return if (file.isDirectory) manager.findDirectory(file) else manager.findFile(file)
            }

            override fun handleElementRename(newElementName: String): PsiElement {
                val newPath =
                    if (key == "entry")
                        path.substringBeforeLast('.', "").let {
                            if (it.isEmpty()) newElementName else "$it.$newElementName"
                        }
                    else
                        path.substringBeforeLast('/', "").let {
                            if (it.isEmpty()) newElementName else "$it/$newElementName"
                        }
                val replacement =
                    PsiFileFactory.getInstance(project)
                        .createFileFromText(
                            "package.blood",
                            BloodFileType,
                            "\"" + newPath.replace("\\", "\\\\").replace("\"", "\\\"") + "\"",
                        )
                return element.replace(replacement.firstChild)
            }
        }
    }
}

private class NewPackage(project: Project, private val directory: VirtualFile) :
    DialogWrapper(project) {
    var name = ""
    var kind = "Executable"

    init {
        title = "New Blood Package"
        setOKButtonText("Create")
        init()
    }

    override fun createCenterPanel() = panel {
        row("Name:") {
            textField().bindText(::name).columns(32).focused().validationOnApply {
                when {
                    !valid(it.text) || !it.text.matches(Regex("[a-z][a-z0-9_]*")) ->
                        error("Use lowercase letters, digits and underscores")
                    directory.findChild(it.text) != null ->
                        error("A file or directory already uses this name")
                    else -> null
                }
            }
        }
        row("Type:") {
            comboBox(listOf("Executable", "Library", "Workspace"))
                .bindItem(::kind.toNullableProperty())
        }
        row {
            comment(
                "A new folder will be created under " +
                    com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(
                        directory.presentableUrl
                    )
            )
        }
    }
}

class CreatePackage : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible =
            e.project != null && e.getData(CommonDataKeys.VIRTUAL_FILE)?.isDirectory == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val dir = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        if (!com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project)) return
        if (project.tools().binary().isBlank()) {
            com.intellij.openapi.options.ShowSettingsUtil.getInstance()
                .showSettingsDialog(project, Toolchains::class.java)
            return
        }
        val dialog = NewPackage(project, dir)
        if (!dialog.showAndGet()) return
        val args = mutableListOf("new", dialog.name)
        when (dialog.kind) {
            "Library" -> args += "--lib"
            "Workspace" -> args += "--workspace"
        }
        object : Task.Backgroundable(project, "Creating Blood package", true) {
                override fun run(indicator: ProgressIndicator) {
                    val out =
                        CapturingProcessHandler(project.tools().command(dir.path, args))
                            .runProcessWithProgressIndicator(indicator, 60000)
                    check(out.exitCode == 0 && !out.isTimeout) {
                        out.stderr.ifBlank { "Blood did not create the package" }
                    }
                }

                override fun onSuccess() {
                    dir.refresh(true, true) {
                        val child = dir.findChild(dialog.name) ?: return@refresh
                        val file =
                            listOf("main.blood", "package.blood", "workspace.blood")
                                .firstNotNullOfOrNull { child.findChild(it) } ?: return@refresh
                        com.intellij.openapi.application.ApplicationManager.getApplication()
                            .invokeLater {
                                if (!project.isDisposed)
                                    OpenFileDescriptor(project, file).navigate(true)
                            }
                    }
                }

                override fun onThrowable(error: Throwable) {
                    Messages.showErrorDialog(
                        project,
                        error.message.orEmpty(),
                        "Cannot Create Blood Package",
                    )
                }
            }
            .queue()
    }
}

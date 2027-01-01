package dev.jetplugins.blood

import com.intellij.codeInsight.daemon.*
import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.*
import com.intellij.openapi.options.*
import com.intellij.openapi.progress.*
import com.intellij.openapi.project.*
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.ui.dsl.builder.*
import java.io.File

internal const val catalogName = "blood-pro-ui.toml"

internal fun Project.uiCatalog() = basePath?.let { File(it, catalogName) }

internal fun Project.relativeUi(file: VirtualFile) =
    relativeUiPath(File(basePath ?: "."), File(file.path))

internal fun relativeUiPath(root: File, file: File): String {
    val relative = file.relativeToOrSelf(root)
    // Avoid filesystem lookups for ordinary project files. A Windows short-name
    // alias can make a local source look as if it were outside the project.
    if (relative.startsWith("..")) {
        try {
            val base = root.toPath().toRealPath()
            val source = file.toPath().toRealPath()
            if (source.startsWith(base))
                return base.relativize(source).toFile().invariantSeparatorsPath
        } catch (_: java.io.IOException) {
            // The file may have disappeared since the VFS query.
        }
    }
    return relative.invariantSeparatorsPath
}

class UiPreviewSettings(private val project: Project) : BoundConfigurable("UI Previews") {
    private val s = project.tools()

    override fun createPanel() = panel {
        row {
            checkBox("Enable embedded Blood UI previews")
                .bindSelected(s::previews)
                .comment(
                    "Reopen UI files after changing this option. Builds start only when requested."
                )
        }
        row { checkBox("Rebuild active previews on save").bindSelected(s::onSave) }
        row("Default viewport:") {
            comboBox(uiSizes).bindItem({ s.viewport }, { s.viewport = it ?: "Fit" })
        }
        row {
            checkBox("Use Canvas 2D instead of automatic WebGPU selection").bindSelected(s::canvas)
        }
        row("wasm-ld:") {
            textField()
                .bindText(s::linker)
                .align(AlignX.FILL)
                .comment("Leave empty to use BLOOD_WASM_LD or PATH. LLVM 23 is recommended.")
        }
        group("Preview runtime") {
            row {
                comment(
                    "Install the sources matching your compiler. Each download from GitHub is about 60 MB and verified by SHA-256."
                )
            }
            for (version in PreviewBuild.versions) {
                row("Blood $version") {
                    val status =
                        label(
                            if (PreviewBuild.archive(version).isFile) "Installed"
                            else "Not installed"
                        )
                    button("Install sources") {
                        val button = it.source as javax.swing.JButton
                        button.isEnabled = false
                        object :
                                Task.Backgroundable(
                                    project,
                                    "Installing Blood $version UI sources",
                                    true,
                                ) {
                                override fun run(indicator: ProgressIndicator) =
                                    PreviewBuild.install(version, indicator)

                                override fun onSuccess() {
                                    status.component.text = "Installed"
                                }

                                override fun onThrowable(error: Throwable) {
                                    Messages.showErrorDialog(
                                        project,
                                        error.message ?: "Download failed",
                                        "Blood UI",
                                    )
                                }

                                override fun onFinished() {
                                    button.isEnabled = true
                                }
                            }
                            .queue()
                    }
                }
            }
            row {
                button("Clear compiled previews") {
                    File(PreviewBuild.root, "modules")
                        .listFiles()
                        ?.filter { it.extension == "wasm" }
                        ?.forEach { it.delete() }
                }
            }
        }
    }

    override fun apply() {
        super.apply()
        if (!s.previews)
            FileEditorManager.getInstance(project).allEditors.filterIsInstance<UiSplit>().forEach {
                it.preview.stop()
                it.setLayout(TextEditorWithPreview.Layout.SHOW_EDITOR)
            }
    }
}

class UiSplit(editor: TextEditor, internal val preview: UiPane) :
    TextEditorWithPreview(editor, preview, "Blood UI", Layout.SHOW_EDITOR) {
    override val splitterProportionKey
        get() = "blood.ui.preview.split"
}

class UiProvider : TextEditorWithPreviewProvider(Provider()), DumbAware {
    override fun getEditorTypeId() = "blood-ui-split"

    override fun createSplitEditor(firstEditor: TextEditor, secondEditor: FileEditor) =
        UiSplit(firstEditor, secondEditor as UiPane)

    private class Provider : FileEditorProvider, DumbAware {
        override fun accept(project: Project, file: VirtualFile): Boolean {
            if (file.extension != "blood" || !project.tools().previews || file.length > 1024 * 1024)
                return false
            val text =
                FileDocumentManager.getInstance().getCachedDocument(file)?.text
                    ?: try {
                        com.intellij.openapi.vfs.VfsUtilCore.loadText(file)
                    } catch (_: java.io.IOException) {
                        return false
                    }
            return uiTargets(text).isNotEmpty()
        }

        override fun createEditor(project: Project, file: VirtualFile) = UiPane(project, file)

        override fun getEditorTypeId() = "blood-ui-preview"

        override fun getPolicy() = FileEditorPolicy.NONE
    }
}

internal fun launchUi(project: Project, file: VirtualFile, offset: Int) {
    if (!project.tools().previews) {
        ShowSettingsUtil.getInstance().showSettingsDialog(project, UiPreviewSettings::class.java)
        return
    }
    val manager = FileEditorManager.getInstance(project)
    fun split() = manager.getAllEditors(file).filterIsInstance<UiSplit>().firstOrNull()
    if (split() == null) {
        manager.closeFile(file)
        OpenFileDescriptor(project, file).navigateInEditor(project, true)
    }
    val ui =
        split()
            ?: return Messages.showInfoMessage(
                project,
                "Reopen this file to enable the split editor.",
                "Blood UI",
            )
    manager.setSelectedEditor(file, "blood-ui-split")
    ui.setLayout(TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW)
    ui.preview.start(offset)
}

class UiMarkers : LineMarkerProvider, DumbAware {
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? = null

    override fun collectSlowLineMarkers(
        elements: List<PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>,
    ) {
        val file = elements.firstOrNull()?.containingFile ?: return
        if (file.textLength > 1024 * 1024 || !file.project.tools().previews) return
        val targets = uiTargets(file.text).associateBy { it.offset }
        for (leaf in elements) {
            if (leaf.firstChild != null) continue
            val t = targets[leaf.textOffset] ?: continue
            result.add(
                NavigationGutterIconBuilder.create(AllIcons.General.LayoutEditorPreview)
                    .setTarget(leaf)
                    .setTooltipText("Preview Blood UI · ${t.model}")
                    .createLineMarkerInfo(leaf) { _, element ->
                        launchUi(
                            element.project,
                            element.containingFile.virtualFile,
                            element.textOffset,
                        )
                    }
            )
        }
    }
}

open class PreviewUi : PsiElementBaseIntentionAction(), DumbAware {
    override fun getFamilyName() = "Preview Blood UI"

    override fun getText() = familyName

    override fun startInWriteAction() = false

    override fun isAvailable(project: Project, editor: Editor?, element: PsiElement) =
        element.language == Blood &&
            element.containingFile.textLength <= 1024 * 1024 &&
            uiTargets(element.containingFile.text).any { it.offset == element.textOffset }

    override fun invoke(project: Project, editor: Editor?, element: PsiElement) =
        launchUi(project, element.containingFile.virtualFile, element.textOffset)
}

class CreateUiFixture : PreviewUi() {
    override fun getFamilyName() = "Create Blood UI Preview"

    override fun invoke(project: Project, editor: Editor?, element: PsiElement) {
        val target =
            uiTargets(element.containingFile.text).firstOrNull { it.offset == element.textOffset }
                ?: return
        val catalog = project.uiCatalog() ?: return
        val path = project.relativeUi(element.containingFile.virtualFile)
        if (path.any { it == '"' || it == '\n' } || path.startsWith("../")) return
        val entry =
            """
[[preview]]
name = "${target.model} / Example"
file = "$path"
model = "${target.model}"
initial = "${target.model} {}"
size = "Fit"
"""
        val vfs = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
        val existing = vfs.refreshAndFindFileByIoFile(catalog)
        val file =
            WriteCommandAction.writeCommandAction(project).withName(familyName).compute<
                VirtualFile,
                RuntimeException,
            > {
                val vf =
                    existing
                        ?: vfs.findFileByIoFile(catalog.parentFile)!!.createChildData(
                            this,
                            catalogName,
                        )
                val doc = FileDocumentManager.getInstance().getDocument(vf)!!
                doc.insertString(
                    doc.textLength,
                    (if (doc.textLength == 0) "version = 1\n" else "\n") + entry,
                )
                vf
            }
        OpenFileDescriptor(
                project,
                file,
                FileDocumentManager.getInstance().getDocument(file)?.textLength ?: 0,
            )
            .navigateInEditor(project, true)
    }
}

class UiPreviewAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible =
            e.getData(CommonDataKeys.VIRTUAL_FILE)?.fileType == BloodFileType
    }

    override fun actionPerformed(e: AnActionEvent) {
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val project = e.project ?: return
        if (uiTargets(editor.document.text).isEmpty())
            return Messages.showInfoMessage(
                project,
                "Open a Blood UI view with draw and on functions or a ui.App implementation.",
                "Blood UI",
            )
        launchUi(project, file, editor.caretModel.offset)
    }
}

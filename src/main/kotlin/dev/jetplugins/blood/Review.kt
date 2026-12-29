package dev.jetplugins.blood

import com.intellij.diff.*
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.ui.*
import com.intellij.psi.*
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.JPanel

internal class Proposal(val file: PsiFile, val edits: List<Edit>) {
    val document = requireNotNull(PsiDocumentManager.getInstance(file.project).getDocument(file))
    val stamp = document.modificationStamp
    val before = document.text
    val after = applyEdits(before, edits)

    fun verify() {
        require(file.isValid && document.modificationStamp == stamp && document.text == before) {
            "The file ${file.name} changed during review. Start the refactoring again."
        }
    }
}

internal class Preview(titleText: String, private val files: List<Proposal>) :
    DialogWrapper(files.first().file.project) {
    private val project = files.first().file.project
    private val viewer = DiffManager.getInstance().createRequestPanel(project, disposable, null)

    init {
        title = titleText
        setOKButtonText("Refactor")
        init()
    }

    override fun createCenterPanel() =
        JPanel(BorderLayout(0, JBUI.scale(8))).apply {
            preferredSize = JBUI.size(1000, 450)
            val paths = files.map {
                it.file.virtualFile.presentableUrl
                    .removePrefix(project.basePath.orEmpty())
                    .trimStart('/', '\\')
            }
            fun select(index: Int) {
                val item = files[index]
                val factory = DiffContentFactory.getInstance()
                viewer.setRequest(
                    SimpleDiffRequest(
                        paths[index],
                        factory.create(project, item.before, BloodFileType),
                        factory.create(project, item.after, BloodFileType),
                        "Current",
                        "Proposed",
                    )
                )
            }
            if (files.size > 1) {
                val chooser = ComboBox(paths.toTypedArray())
                chooser.accessibleContext.accessibleName = "Changed file"
                chooser.addActionListener { select(chooser.selectedIndex) }
                add(
                    JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                        add(
                            JBLabel("Review ${files.size} files").apply { labelFor = chooser },
                            BorderLayout.WEST,
                        )
                        add(chooser, BorderLayout.CENTER)
                    },
                    BorderLayout.NORTH,
                )
            }
            add(viewer.component, BorderLayout.CENTER)
            select(0)
        }
}

internal fun review(title: String, changes: Map<PsiFile, List<Edit>>) {
    Licensing.problem()?.let { throw IllegalArgumentException(it) }
    val files = changes.map { Proposal(it.key, it.value) }.filter { it.before != it.after }
    if (files.isEmpty() || !Preview(title, files).showAndGet()) return
    files.forEach { it.verify() }
    if (
        !checkProposal(
            files.associate { it.file to it.after },
            files.any { item -> item.edits.any { it.requiresCompiler } },
        )
    )
        return
    commitEdits(title, files)
}

internal fun commitEdits(title: String, files: List<Proposal>) {
    val project = files.first().file.project
    val manager = FileDocumentManager.getInstance()
    if (files.any { !manager.requestWriting(it.document, project) }) return
    WriteCommandAction.writeCommandAction(project, *files.map { it.file }.toTypedArray())
        .withName(title)
        .withGlobalUndo()
        .run<RuntimeException> {
            files.forEach { it.verify() }
            for (item in files) {
                for (edit in item.edits.sortedByDescending { it.range.startOffset }) {
                    item.document.replaceString(
                        edit.range.startOffset,
                        edit.range.endOffset,
                        edit.replacement,
                    )
                }
                PsiDocumentManager.getInstance(project).commitDocument(item.document)
            }
        }
}

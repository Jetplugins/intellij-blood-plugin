package dev.jetplugins.blood

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiManager
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.*

internal fun patchBlood(source: String, diff: String): String {
    val lines = source.split('\n')
    val out = mutableListOf<String>()
    var pos = 0
    var active = false
    val header = Regex("""@@ -(\d+)(?:,(\d+))? \+\d+(?:,\d+)? @@.*""")
    for (line in diff.lines()) {
        val match = header.matchEntire(line)
        if (match != null) {
            val at = match.groupValues[1].toInt() - (if (match.groupValues[2] == "0") 0 else 1)
            require(at in pos..lines.size) { "Invalid hunk position" }
            out += lines.subList(pos, at)
            pos = at
            active = true
        } else if (active && line.isNotEmpty()) {
            val value = line.drop(1)
            when (line.first()) {
                '-',
                ' ' -> {
                    require(lines.getOrNull(pos++) == value) {
                        "Source changed since preview. Analyze again."
                    }
                    if (line.first() == ' ') out += value
                }
                '+' -> out += value
                else -> error("Unsupported migration diff")
            }
        }
    }
    require(active) { "No applicable migration hunks" }
    return (out + lines.drop(pos)).joinToString("\n")
}

class MigrationAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project?.basePath != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val ctx = BloodContext(e.project ?: return, null, e.getData(CommonDataKeys.VIRTUAL_FILE))
        ctx.safe { ctx.upgrade() }
    }
}

private fun BloodContext.upgrade() {
    val workspace = migrationWorkspace(root, java.io.File(project.basePath ?: root.path))
    val current =
        JBTextField(projectPin(workspace?.parentFile) ?: projectPin(root) ?: previousRelease, 14)
    val target = JBTextField(release, 14)
    val dialog =
        object : DialogWrapper(project) {
            init {
                title = "Migrate Blood Compiler Version"
                setOKButtonText("Preview Migration")
                init()
            }

            override fun getPreferredFocusedComponent() = current

            override fun createCenterPanel() = panel {
                row("&Current version:") { cell(current).align(AlignX.FILL) }
                row("&Target version:") { cell(target).align(AlignX.FILL) }
                row { comment("Review changes before applying them to the package.") }
            }

            override fun doValidate(): ValidationInfo? {
                for (field in listOf(current, target)) {
                    if (!field.text.trim().matches(Regex("""\d+\.\d+\.\d+""")))
                        return ValidationInfo("Enter a version such as $release", field)
                }
                if (current.text.trim() == target.text.trim())
                    return ValidationInfo("Choose a different target version", target)
                return null
            }
        }
    if (!dialog.showAndGet()) return
    val from = current.text.trim()
    val to = target.text.trim()
    if (to in listOf("0.0.27", "0.0.28", "0.0.29", "0.0.30"))
        checkMigrationManifests(workspace, to) { previewMigration(from, to) }
    else previewMigration(from, to)
}

private fun BloodContext.previewMigration(from: String, to: String) {
    cli(listOf("--json", "rewrite", "--from", from, "--to", to)) { raw ->
        val data = com.google.gson.JsonParser.parseString(raw).asJsonObject
        require(data.field("applied") == "false") { raw }
        val files = data.rows("files")
        val notes =
            data.rows("notes").joinToString("\n\n") {
                it.field("path") + " · " + it.field("line") + "   " + it.field("message")
            }
        val title = "Blood $from → $to"
        if (
            !details(
                title,
                "${files.size} proposed file changes\n\n" +
                    notes.ifBlank { "No manual migration notes." },
                if (files.isEmpty()) "Close" else "Review Changes",
            ) || files.isEmpty()
        )
            return@cli
        val proposals = files.map { item ->
            val src = root.resolve(item.field("path")).canonicalFile
            require(
                src.toPath().startsWith(root.canonicalFile.toPath()) && src.extension == "blood"
            ) {
                "Migration includes a file outside this package. Run the workspace migration manually."
            }
            val vf =
                LocalFileSystem.getInstance().refreshAndFindFileByIoFile(src)
                    ?: error("Missing $src")
            val psi = PsiManager.getInstance(project).findFile(vf) ?: error("Cannot load $src")
            Proposal(
                psi,
                listOf(
                    Edit(TextRange(0, psi.textLength), patchBlood(psi.text, item.field("diff")))
                ),
            )
        }
        if (Preview(title, proposals).showAndGet()) {
            commitEdits(title, proposals)
            if (
                proposals.all { it.document.text == it.after } &&
                    confirm(
                        "Check the migrated sources and run tests? Use Undo to roll back the migration.",
                        "Check and Test",
                    )
            )
                cli(listOf("check")) { cli(listOf("test")) }
        }
    }
}

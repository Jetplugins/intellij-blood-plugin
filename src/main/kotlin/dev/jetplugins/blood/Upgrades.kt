package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiManager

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

internal fun BloodContext.upgrade() {
    val from = ask("Migrate from Blood version", projectPin(root) ?: "0.0.26") ?: return
    val to = ask("Target compiler version", release) ?: return
    require(listOf(from, to).all { it.matches(Regex("""\d+\.\d+\.\d+""")) }) {
        "Enter a version such as $release"
    }
    if (to == "0.0.27" && !checkGrants()) return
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

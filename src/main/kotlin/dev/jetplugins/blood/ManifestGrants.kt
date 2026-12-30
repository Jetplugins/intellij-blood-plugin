package dev.jetplugins.blood

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import java.io.File

internal data class ManifestEdge(
    val grant: Boolean,
    val start: Int,
    val end: Int,
    val source: String?,
)

internal fun manifestEdges(text: String): List<ManifestEdge> {
    val code = uiCode(text)
    val result = mutableListOf<ManifestEdge>()
    val token = Regex("""\b(Dep|Grant)\s*\{|\bsource\s*:\s*\.(\w+)|[{}]""")
    var start = -1
    var depth = 0
    var grant = false
    var origin: String? = null
    for (m in token.findAll(code)) {
        val (kind, src) = m.destructured
        when {
            kind.isNotEmpty() && start < 0 -> {
                start = m.range.first
                grant = kind == "Grant"
                depth = 1
                origin = null
            }
            start < 0 -> continue
            src.isNotEmpty() -> if (depth == 1) origin = src
            m.value.endsWith("{") -> depth++
            m.value == "}" ->
                if (--depth == 0) {
                    result += ManifestEdge(grant, start, m.range.last + 1, origin)
                    start = -1
                }
        }
    }
    return result
}

internal fun grantIssues(text: String, file: File): List<InsightRow> {
    val issues = mutableListOf<InsightRow>()
    var line = 1
    var cursor = 0
    for (edge in manifestEdges(text)) {
        if (!edge.grant || edge.source in setOf("Blood", "Git")) continue
        while (cursor < edge.start) {
            if (text[cursor] == '\n') line++
            cursor++
        }
        val body = text.substring(edge.start, edge.end)
        val name =
            Regex("""\bvia\s*:\s*\[([^]]+)]""")
                .find(body)
                ?.groupValues
                ?.get(1)
                ?.replace("\"", "")
                ?.replace(Regex(""",\s*"""), " → ") ?: file.name
        issues +=
            InsightRow(
                file.name,
                line.toString(),
                name,
                "For an official package, add source: .Blood. For Git, copy the dependency’s .Git URL and optional path. Run migration again after editing.",
                BloodLocation(file.path, line, 1, "Grant source"),
            )
    }
    return issues
}

internal fun migrationWorkspace(root: File, projectRoot: File): File? =
    generateSequence(root) { it.parentFile }
        .takeWhile { it.toPath().startsWith(projectRoot.toPath()) }
        .map { it.resolve("workspace.blood") }
        .firstOrNull { it.isFile }

internal fun BloodContext.checkGrants(workspace: File?, onReady: () -> Unit) {
    FileDocumentManager.getInstance().saveAllDocuments()
    object : Task.Backgroundable(project, "Checking Blood grant sources", true) {
            private var rows = emptyList<InsightRow>()

            override fun run(indicator: ProgressIndicator) {
                rows =
                    listOfNotNull(workspace, root.resolve("package.blood"))
                        .filter { it.isFile && it.length() < 1048576 }
                        .flatMap {
                            indicator.checkCanceled()
                            grantIssues(it.readText(), it)
                        }
            }

            override fun onThrowable(error: Throwable) {
                if (!this@checkGrants.project.isDisposed)
                    fail(error.message ?: "Cannot read Blood manifest")
            }

            override fun onSuccess() {
                if (this@checkGrants.project.isDisposed) return
                safe {
                    if (rows.isEmpty()) onReady()
                    else
                        explore(
                            "Review Grant Sources",
                            "Blood 0.0.27 requires a source for every grant.\nOpen each grant and match its source to the dependency.",
                            rows,
                            listOf("Manifest", "Line", "Dependency path"),
                        )
                }
            }
        }
        .queue()
}

package dev.jetplugins.blood

import com.intellij.openapi.fileEditor.FileDocumentManager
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
                "Grant source",
                line.toString(),
                name,
                file.name +
                    " · Match the granted package’s source. Use source: .Blood or source: .Git { url: … } with an optional path. Then run migration again.",
                BloodLocation(file.path, line, 1, "Grant source"),
            )
    }
    return issues
}

internal fun BloodContext.checkGrants(): Boolean {
    FileDocumentManager.getInstance().saveAllDocuments()
    val workspace =
        generateSequence(root) { it.parentFile }
            .takeWhile { it.path.startsWith(project.basePath ?: root.path) }
            .map { it.resolve("workspace.blood") }
            .firstOrNull { it.isFile }
    val rows =
        listOfNotNull(workspace, root.resolve("package.blood"))
            .filter { it.isFile && it.length() < 1048576 }
            .flatMap { grantIssues(it.readText(), it) }
    if (rows.isEmpty()) return true
    explore(
        "Review grant sources",
        "Blood 0.0.27 requires a source for every grant.\nCheck each dependency before granting access.",
        rows,
        listOf("Issue", "Line", "Dependency path"),
    )
    return false
}

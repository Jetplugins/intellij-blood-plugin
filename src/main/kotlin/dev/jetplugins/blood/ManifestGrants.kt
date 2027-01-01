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

// Blood rewrite reports provider uses, but removed dependencies can prevent it loading a package.
internal fun backendIssues(text: String, file: File): List<InsightRow> {
    if (".openssl" !in text) return emptyList()
    val rows = mutableListOf<InsightRow>()
    var line = 1
    var cursor = 0
    for (edge in manifestEdges(text)) {
        if (edge.source != null && edge.source != "Blood") continue
        val lexer = BloodLexer().apply { start(text, edge.start, edge.end, 0) }
        var field = ""
        var depth = 0
        while (lexer.tokenType != null) {
            val token = lexer.tokenText
            when {
                token == "{" -> depth++
                token == "}" -> depth--
                depth != 1 -> Unit
                token == "]" -> field = ""
                token.firstOrNull()?.isLetter() == true -> field = token
                token == "\"tls.openssl\"" || token == "\"crypto.openssl\"" -> {
                    if (field == (if (edge.grant) "via" else "name")) {
                        while (cursor < lexer.tokenStart) if (text[cursor++] == '\n') line++
                        val old = token.trim('"')
                        val replacement = old.substringBefore('.') + ".awslc"
                        val detail =
                            if (edge.grant)
                                "Update the grant path to use $replacement and check the matching dependency."
                            else
                                "Replace $old with $replacement and review allow_ffi: true" +
                                    (if (old == "tls.openssl") " and caps: [.Fs, .Random]"
                                    else "") +
                                    ". Update the corresponding Sys and Live providers."
                        rows +=
                            InsightRow(
                                file.name,
                                line.toString(),
                                "$old → $replacement",
                                detail,
                                BloodLocation(file.path, line, 1, "Removed backend"),
                            )
                    }
                }
            }
            lexer.advance()
        }
    }
    return rows
}

// A grant authorizes its final via entry, not every package in the chain.
internal fun randomCapabilityIssues(text: String, file: File): List<InsightRow> {
    if ("crypto.awslc" !in text) return emptyList()
    val rows = mutableListOf<InsightRow>()
    var cursor = 0
    var line = 1
    for (edge in manifestEdges(text)) {
        if (edge.source != null && edge.source != "Blood") continue
        val lexer = BloodLexer().apply { start(text, edge.start, edge.end, 0) }
        var depth = 0
        var field = ""
        var lastName = ""
        var random = false
        var offset = edge.start
        while (lexer.tokenType != null) {
            val token = lexer.tokenText
            when {
                token == "{" -> depth++
                token == "}" -> depth--
                depth != 1 -> Unit
                token == "]" -> field = ""
                token == "Random" && field == "caps" -> random = true
                token == "via" || token == "name" || token == "caps" -> field = token
                token.startsWith('"') && field == (if (edge.grant) "via" else "name") -> {
                    lastName = token
                    offset = lexer.tokenStart
                }
            }
            lexer.advance()
        }
        if (random || lastName != "\"crypto.awslc\"") continue
        while (cursor < offset) if (text[cursor++] == '\n') line++
        rows +=
            InsightRow(
                file.name,
                line.toString(),
                if (edge.grant) "Grant for crypto.awslc" else "Dependency on crypto.awslc",
                "Review access to system randomness. If you approve, add .Random to the existing caps list or add caps: [.Random] to this entry.",
                BloodLocation(file.path, line, 1, "Missing .Random"),
            )
    }
    return rows
}

internal fun migrationWorkspace(root: File, projectRoot: File): File? =
    generateSequence(root) { it.parentFile }
        .takeWhile { it.toPath().startsWith(projectRoot.toPath()) }
        .map { it.resolve("workspace.blood") }
        .firstOrNull { it.isFile }

internal fun BloodContext.checkMigrationManifests(
    workspace: File?,
    target: String,
    onReady: () -> Unit,
) {
    FileDocumentManager.getInstance().saveAllDocuments()
    object : Task.Backgroundable(project, "Checking Blood manifests", true) {
            private val grants = mutableListOf<InsightRow>()
            private val backends = mutableListOf<InsightRow>()
            private val capabilities = mutableListOf<InsightRow>()

            override fun run(indicator: ProgressIndicator) {
                listOfNotNull(workspace, root.resolve("package.blood"))
                    .filter { it.isFile && it.length() < 1048576 }
                    .forEach {
                        indicator.checkCanceled()
                        val text = it.readText()
                        grants += grantIssues(text, it)
                        if (target != "0.0.27") backends += backendIssues(text, it)
                        if (target == "0.0.29" || target == "0.0.30")
                            capabilities += randomCapabilityIssues(text, it)
                    }
            }

            override fun onThrowable(error: Throwable) {
                if (!this@checkMigrationManifests.project.isDisposed)
                    fail(error.message ?: "Cannot read Blood manifest")
            }

            override fun onSuccess() {
                if (this@checkMigrationManifests.project.isDisposed) return
                safe {
                    if (backends.isNotEmpty())
                        explore(
                            "Review Removed Backends",
                            "Blood $target replaces the OpenSSL packages.\nUpdate the listed entries, then preview the migration again.",
                            backends,
                            listOf("Manifest", "Line", "Package change"),
                        )
                    else if (grants.isNotEmpty())
                        explore(
                            "Review Grant Sources",
                            "Blood $target requires a source for every grant.\nOpen each grant and match its source to the dependency.",
                            grants,
                            listOf("Manifest", "Line", "Dependency path"),
                        )
                    else if (capabilities.isNotEmpty())
                        explore(
                            "Review Package Permissions",
                            "Blood $target requires .Random for crypto.awslc.\nReview each entry before granting access.",
                            capabilities,
                            listOf("Manifest", "Line", "Affected entry"),
                        )
                    else onReady()
                }
            }
        }
        .queue()
}

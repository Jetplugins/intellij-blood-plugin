package dev.jetplugins.blood

import com.google.gson.JsonParser
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.lang.annotation.*
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import java.io.File

data class Finding(
    val line: Int,
    val column: Int,
    val rule: String,
    val message: String,
    val warning: Boolean,
)

data class LintInput(val binary: String, val directory: File, val source: File, val stamp: Long)

data class LintReport(val stamp: Long, val findings: List<Finding>)

/** Only lint the saved file. Compiler errors on unsaved buffers belong to the language server. */
class Lint : ExternalAnnotator<LintInput, LintReport>() {
    override fun collectInformation(file: PsiFile, editor: Editor, hasErrors: Boolean): LintInput? {
        val project = file.project
        if (!project.tools().lint || hasErrors || !TrustedProjects.isProjectTrusted(project))
            return null
        if (
            com.intellij.openapi.fileEditor.FileDocumentManager.getInstance()
                .isDocumentUnsaved(editor.document)
        )
            return null
        val path = file.virtualFile ?: return null
        val dir = path.manifest()?.parent ?: return null
        val binary = project.tools().binary().takeIf { it.isNotEmpty() } ?: return null
        return LintInput(binary, File(dir.path), File(path.path), editor.document.modificationStamp)
    }

    override fun doAnnotate(info: LintInput): LintReport? {
        try {
            val cmd =
                com.intellij.execution.configurations
                    .GeneralCommandLine(info.binary, "--json", "lint")
                    .withWorkDirectory(info.directory)
                    .withEnvironment("BLOOD_TOOLCHAIN_AUTO", "0")
                    .withEnvironment("BLOOD_OFFLINE", "1")
            val proc = CapturingProcessHandler(cmd)
            val indicator = ProgressManager.getInstance().progressIndicator
            val out =
                if (indicator == null) proc.runProcess(20000)
                else proc.runProcessWithProgressIndicator(indicator, 20000)
            if (out.isTimeout || out.stdout.isBlank()) return null
            return LintReport(info.stamp, parse(out.stdout, info.directory, info.source))
        } catch (e: com.intellij.openapi.progress.ProcessCanceledException) {
            throw e
        } catch (e: Exception) {
            com.intellij.openapi.diagnostic.Logger.getInstance(Lint::class.java)
                .debug("Blood lint failed", e)
            return null
        }
    }

    override fun apply(file: PsiFile, annotationResult: LintReport, holder: AnnotationHolder) {
        val doc =
            com.intellij.psi.PsiDocumentManager.getInstance(file.project).getDocument(file)
                ?: return
        if (doc.modificationStamp != annotationResult.stamp) return
        for (f in annotationResult.findings) {
            if (f.line !in 1..doc.lineCount) continue
            val start = doc.getLineStartOffset(f.line - 1) + f.column - 1
            val end = doc.getLineEndOffset(f.line - 1)
            if (f.column < 1 || start >= end) continue
            val range = file.findElementAt(start)?.textRange ?: TextRange(start, end)
            holder
                .newAnnotation(
                    if (f.warning) HighlightSeverity.WARNING else HighlightSeverity.WEAK_WARNING,
                    f.message + " [" + f.rule + "]",
                )
                .range(range)
                .create()
        }
    }

    companion object {
        fun parse(json: String, root: File, source: File): List<Finding> {
            val raw =
                JsonParser.parseString(json).asJsonObject.getAsJsonArray("findings")
                    ?: return emptyList()
            return raw.mapNotNull {
                val finding = it.asJsonObject
                val span = finding.getAsJsonObject("span") ?: return@mapNotNull null
                val filename = span["file"]?.asString ?: return@mapNotNull null
                if (root.resolve(filename).canonicalFile != source.canonicalFile)
                    return@mapNotNull null
                Finding(
                    span["line"].asInt,
                    span["col"].asInt,
                    finding["rule"].asString,
                    finding["message"].asString,
                    finding["severity"].asString == "warning",
                )
            }
        }
    }
}

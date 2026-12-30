package dev.jetplugins.blood

import com.google.gson.JsonParser
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.*
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.*
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.TimeUnit

internal fun derivedSymbols(source: String): List<String> {
    if ("@derive" !in source) return emptyList()
    val token =
        Regex(
            """\bnamespace\s+([\w.]+)|@derive\s*\([^)]*\)\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:(?:pub|priv)\s+)?(?:struct|enum|service)\s+(\w+)"""
        )
    var ns = ""
    return buildList {
        for (m in token.findAll(uiCode(source))) {
            val (scope, name) = m.destructured
            if (scope.isNotEmpty()) ns = scope
            else add(listOf(ns, name).filter(String::isNotBlank).joinToString("."))
        }
    }
        .distinct()
}

class DeriveUpdates : FileEditorManagerListener, FileDocumentManagerListener {
    override fun fileOpened(source: FileEditorManager, file: VirtualFile) {
        if (file.fileType == BloodFileType && file.isInLocalFileSystem)
            source.project.service<DeriveQueue>().refresh(file)
    }

    override fun beforeDocumentSaving(document: Document) {
        val file = FileDocumentManager.getInstance().getFile(document) ?: return
        if (file.fileType != BloodFileType) return
        ApplicationManager.getApplication().invokeLater {
            for (p in ProjectManager.getInstance().openProjects) if (
                !p.isDisposed && FileEditorManager.getInstance(p).isFileOpen(file)
            )
                p.service<DeriveQueue>().refresh(file)
        }
    }
}

@Service(Service.Level.PROJECT)
internal class DeriveQueue(private val project: Project) : com.intellij.openapi.Disposable {
    private val tasks = mutableMapOf<VirtualFile, java.util.concurrent.ScheduledFuture<*>>()
    private val worker =
        AppExecutorUtil.createBoundedScheduledExecutorService("Blood generated members", 1)

    override fun dispose() {
        worker.shutdownNow()
    }

    fun refresh(file: VirtualFile) {
        if (
            !file.isValid ||
                file.length > 1_000_000 ||
                !TrustedProjects.isProjectTrusted(project) ||
                Licensing.problem() != null
        )
            return
        val document = FileDocumentManager.getInstance().getCachedDocument(file) ?: return
        val stamp = document.modificationStamp
        val snapshot = document.immutableCharSequence
        tasks.remove(file)?.cancel(false)
        tasks.entries.removeIf { it.value.isDone }
        if (tasks.size >= 24 || !snapshot.contains("@derive")) return
        val ctx = BloodContext(project, null, file)
        val settings = project.tools()
        tasks[file] =
            worker.schedule(
                {
                    if (
                        project.isDisposed ||
                            document.modificationStamp != stamp ||
                            settings.binary().isBlank()
                    )
                        return@schedule
                    for (symbol in derivedSymbols(snapshot.toString()).take(24)) {
                        if (
                            project.isDisposed ||
                                !file.isValid ||
                                document.modificationStamp != stamp ||
                                !TrustedProjects.isProjectTrusted(project)
                        )
                            break
                        val command =
                            settings
                                .command(
                                    ctx.root.path,
                                    listOf("--json", "show", "--expanded", symbol),
                                )
                                .withEnvironment("BLOOD_OFFLINE", "1")
                        val code =
                            try {
                                val output = CapturingProcessHandler(command).runProcess(15000)
                                if (output.exitCode != 0 || output.stdout.length > 524288) continue
                                expanded(JsonParser.parseString(output.stdout).asJsonObject)
                            } catch (e: com.intellij.openapi.progress.ProcessCanceledException) {
                                throw e
                            } catch (_: Exception) {
                                continue
                            }
                        ApplicationManager.getApplication().invokeLater {
                            if (
                                !project.isDisposed &&
                                    file.isValid &&
                                    document.modificationStamp == stamp &&
                                    !FileDocumentManager.getInstance().isDocumentUnsaved(document)
                            ) {
                                ctx.indexExpansion(
                                    symbol,
                                    LightVirtualFile("$symbol.generated.blood", BloodFileType, code)
                                        .apply { isWritable = false },
                                    code,
                                    file,
                                )
                            }
                        }
                    }
                },
                450,
                TimeUnit.MILLISECONDS,
            )
    }
}

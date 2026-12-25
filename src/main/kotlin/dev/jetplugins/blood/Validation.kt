package dev.jetplugins.blood

import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Typecheck a proposed edit without saving over any of the user's documents. */
fun checkProposal(file: PsiFile, proposed: String): Boolean {
    val project = file.project
    val compiler = project.tools().binary()
    if (compiler.isEmpty()) return true
    require(TrustedProjects.isProjectTrusted(project)) {
        "Trust this project before checking edits with Blood"
    }
    val actual = file.virtualFile?.toNioPath() ?: return false
    val pkg = file.virtualFile.manifest()?.parent?.toNioPath() ?: return true
    val root =
        generateSequence(pkg) { it.parent }
            .firstOrNull { Files.isRegularFile(it.resolve("workspace.blood")) } ?: pkg
    val projectRoot = project.basePath?.let { Path.of(it) }
    require(projectRoot != null && root.startsWith(projectRoot)) {
        "Open the workspace root to validate this edit"
    }
    val docs = FileDocumentManager.getInstance()
    val changed =
        docs.unsavedDocuments
            .mapNotNull { doc ->
                docs
                    .getFile(doc)
                    ?.takeIf { it.isInLocalFileSystem }
                    ?.let { it.toNioPath() to doc.text }
            }
            .toMap()
    var error: String? = null
    val success =
        ProgressManager.getInstance()
            .runProcessWithProgressSynchronously(
                Runnable {
                    val indicator = ProgressManager.getInstance().progressIndicator
                    val temp = Files.createTempDirectory("blood-refactor")
                    try {
                        Files.walk(root).use { paths ->
                            paths.forEach { path ->
                                indicator.checkCanceled()
                                if (
                                    (path.toString().endsWith(".blood") ||
                                        path.fileName.toString() == "package.lock") &&
                                        Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                                ) {
                                    val dest = temp.resolve(root.relativize(path))
                                    Files.createDirectories(dest.parent)
                                    val contents = if (path == actual) proposed else changed[path]
                                    if (contents == null) Files.copy(path, dest)
                                    else Files.writeString(dest, contents)
                                }
                            }
                        }
                        val cmd =
                            project
                                .tools()
                                .command(
                                    temp.resolve(root.relativize(pkg)).toString(),
                                    listOf("check"),
                                )
                                .withEnvironment("BLOOD_OFFLINE", "1")
                        val out =
                            CapturingProcessHandler(cmd)
                                .runProcessWithProgressIndicator(indicator, 45000)
                        if (out.isTimeout || out.exitCode != 0)
                            error =
                                (out.stderr + out.stdout).take(1200).ifBlank {
                                    "Blood check timed out"
                                }
                    } catch (e: java.io.IOException) {
                        error = e.message ?: "Cannot prepare the Blood workspace"
                    } catch (e: com.intellij.execution.ExecutionException) {
                        error = e.message ?: "Cannot run Blood check"
                    } finally {
                        temp.toFile().deleteRecursively()
                    }
                },
                "Checking Blood edits",
                true,
                project,
            )
    require(error == null) { "Blood could not verify these changes.\n" + error }
    return success
}

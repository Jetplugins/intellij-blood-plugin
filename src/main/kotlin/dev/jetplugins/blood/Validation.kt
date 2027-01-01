package dev.jetplugins.blood

import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

// IntelliJ's project path can use Windows short names while the VFS uses long names.
internal fun containsWorkspace(projectRoot: Path, workspace: Path): Boolean =
    workspace.toRealPath().startsWith(projectRoot.toRealPath())

/** Typecheck a proposed edit without saving over any of the user's documents. */
fun checkProposal(proposals: Map<PsiFile, String>, requiresCompiler: Boolean = false): Boolean {
    val file = proposals.keys.first()
    val project = file.project
    val compiler = project.tools().binary()
    require(!requiresCompiler || (compiler.isNotBlank() && file.virtualFile?.manifest() != null)) {
        "Open a Blood package and configure the compiler to verify ownership and effects"
    }
    if (compiler.isEmpty()) return true
    require(TrustedProjects.isProjectTrusted(project)) {
        "Trust this project before checking edits with Blood"
    }
    val edits = proposals.mapKeys { it.key.virtualFile.toNioPath() }
    val pkg = file.virtualFile.manifest()?.parent?.toNioPath() ?: return true
    require(proposals.keys.all { it.virtualFile.manifest()?.parent?.toNioPath() == pkg }) {
        "Changes must belong to one Blood package"
    }
    val root =
        generateSequence(pkg) { it.parent }
            .firstOrNull { Files.isRegularFile(it.resolve("workspace.blood")) } ?: pkg
    val projectRoot = project.basePath?.let { Path.of(it) }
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
                        if (projectRoot == null || !containsWorkspace(projectRoot, root)) {
                            error = "Open the workspace root to validate this edit"
                            return@Runnable
                        }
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
                                    val contents = edits[path] ?: changed[path]
                                    if (contents == null) Files.copy(path, dest)
                                    else Files.writeString(dest, contents)
                                }
                            }
                        }
                        require(
                            edits.keys.all {
                                it.startsWith(root) &&
                                    Files.isRegularFile(temp.resolve(root.relativize(it)))
                            }
                        ) {
                            "Cannot validate files outside this package"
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

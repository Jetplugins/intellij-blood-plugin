package dev.jetplugins.blood

import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.*
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.*
import java.io.File

private val attached = Key.create<Map<String, VirtualFile>>("blood.packages")

class AttachedSources : AdditionalLibraryRootsProvider() {
    override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> =
        project
            .getUserData(attached)
            .orEmpty()
            .values
            .distinct()
            .filter { it.isValid }
            .map { SyntheticLibrary.newImmutableLibrary(listOf(it)) }
}

internal fun BloodContext.sources() {
    val name =
        ask("Installed package name", word)?.takeIf { it.matches(Regex("""[\w.]+""")) } ?: return
    val old = project.getUserData(attached).orEmpty()
    val key = root.path + "#" + name
    fun update(value: VirtualFile?) {
        val new = if (value == null) old - key else old + (key to value)
        project.putUserData(attached, new)
        AdditionalLibraryRootsListener.fireAdditionalLibraryChanged(
            project,
            "Blood dependencies",
            old.values,
            new.values,
            "Blood package source attachment",
        )
    }
    if (
        key in old &&
            confirm(
                "Remove attached sources for $name from the IDE? The package stays installed.",
                "Detach",
            )
    ) {
        update(null)
        return
    }
    json("pkg", "info", name) { report ->
        val base =
            System.getenv("BLOOD_PKG_CACHE")?.let { File(it) }
                ?: if (com.intellij.openapi.util.SystemInfo.isWindows)
                    File(System.getenv("LOCALAPPDATA"), "blood/cache/v1/pkgs")
                else File(System.getProperty("user.home"), ".cache/blood/v1/pkgs")
        val folder =
            report.field("cache_path").takeIf { it.isNotBlank() }?.let { File(it).canonicalFile }
                ?: error("No cached source. Fetch locked dependencies first.")
        require(
            folder.isDirectory &&
                folder != base.canonicalFile &&
                folder.toPath().startsWith(base.canonicalFile.toPath())
        ) {
            "Source outside the configured Blood package cache."
        }
        if (!confirm("Index $folder for $name until the project closes?", "Attach")) return@json
        val vf =
            LocalFileSystem.getInstance().refreshAndFindFileByIoFile(folder)
                ?: error("Missing package cache.")
        update(vf)
        val files = vf.children.filter { !it.isDirectory && it.extension == "blood" }
        if (files.isNotEmpty())
            choose("$name sources", files.map { it.name }.sorted()) { selected ->
                OpenFileDescriptor(project, files.first { it.name == selected })
                    .navigateInEditor(project, true)
            }
    }
}

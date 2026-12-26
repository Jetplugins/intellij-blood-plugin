package dev.jetplugins.blood

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import java.io.File

/** Fast namespace lookup from the public API indexes shipped with the compiler. */
@Service(Service.Level.PROJECT)
class Libraries {
    data class Entry(
        val name: String,
        val signature: String,
        val source: File? = null,
        val line: Int = 0,
    )

    private var stamp = ""
    private var groups = emptyMap<String, List<Entry>>()

    @Synchronized
    fun members(binary: String, namespace: String): List<Entry> {
        if (binary.isBlank()) return emptyList()
        val home = File(binary).canonicalFile.parentFile ?: return emptyList()
        val sources = listOf("std.sig", "pkg.sig").map { File(home, "share/skill/$it") }
        val current = sources.joinToString { it.path + ":" + it.lastModified() }
        if (stamp != current) {
            val index = linkedMapOf<String, MutableMap<String, Entry>>()
            for (source in sources.filter { it.isFile }) {
                source.bufferedReader().useLines { lines ->
                    lines.forEachIndexed { number, line ->
                        val path =
                            declaration.find(line)?.groupValues?.get(1) ?: return@forEachIndexed
                        val owner = path.substringBeforeLast('.', "")
                        val name = path.substringAfterLast('.')
                        index.getOrPut(owner) { linkedMapOf() }[name] =
                            Entry(name, line, source, number)
                        var parent = owner
                        while (parent.isNotEmpty()) {
                            val child = parent.substringAfterLast('.')
                            parent = parent.substringBeforeLast('.', "")
                            index
                                .getOrPut(parent) { linkedMapOf() }
                                .putIfAbsent(child, Entry(child, "namespace"))
                        }
                    }
                }
            }
            groups = index.mapValues { it.value.values.toList() }
            stamp = current
        }
        return groups[namespace].orEmpty()
    }

    companion object {
        private val declaration =
            Regex("""^(?:fn|enum|struct|const|type|service|trait)\s+([\w.]+)""")
    }
}

fun qualifier(place: PsiElement): String {
    var prev = place.prevCode()
    val parts = mutableListOf<String>()
    while (prev?.text == ".") {
        val name = prev.prevCode() as? NameNode ?: break
        parts += name.text
        prev = name.prevCode()
    }
    return parts.asReversed().joinToString(".")
}

fun Project.libraryMembers(path: String) = service<Libraries>().members(tools().binary(), path)

class LibrarySymbol(private val context: NameNode, val entry: Libraries.Entry) :
    com.intellij.psi.impl.FakePsiElement() {
    override fun getParent(): PsiElement = context

    override fun getLanguage() = Blood

    override fun getName() = entry.name

    override fun getText() = entry.signature

    override fun isWritable() = false

    override fun canNavigate() = entry.source?.isFile == true

    override fun canNavigateToSource() = canNavigate()

    override fun navigate(requestFocus: Boolean) {
        val source = entry.source ?: return
        val file =
            com.intellij.openapi.vfs.LocalFileSystem.getInstance()
                .refreshAndFindFileByIoFile(source) ?: return
        com.intellij.openapi.fileEditor
            .OpenFileDescriptor(project, file, entry.line, 0)
            .navigate(requestFocus)
    }
}

fun NameNode.librarySymbol(): LibrarySymbol? {
    val path = qualifier(this)
    if (path.isEmpty() || path.substringBefore('.') in setOf("self", "this")) return null
    val type = receiverType(ScopeResolver.visible(this), path)
    val entry =
        project.libraryMembers(path).firstOrNull { it.name == name && it.source != null }
            ?: project.libraryMembers(standardOwner(type)).firstOrNull {
                it.name == name && it.source != null
            }
            ?: return null
    return LibrarySymbol(this, entry)
}

fun standardOwner(type: String) = if (type == "str") "std.text" else "std." + type

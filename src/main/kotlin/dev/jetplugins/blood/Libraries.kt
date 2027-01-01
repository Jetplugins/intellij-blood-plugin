package dev.jetplugins.blood

import com.google.gson.JsonParser
import com.intellij.execution.ExecutionException
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.testFramework.LightVirtualFile
import java.io.File

/** Fast namespace lookup from the public API indexes shipped with the compiler. */
@Service(Service.Level.PROJECT)
class Libraries {
    data class Entry(
        val name: String,
        val signature: String,
        val source: File? = null,
        val line: Int = 0,
        val qualifiedName: String = name,
    )

    private var stamp = ""
    private var groups = emptyMap<String, List<Entry>>()

    @Synchronized
    fun members(binary: String, namespace: String): List<Entry> {
        if (binary.isBlank()) return emptyList()
        val home = File(binary).canonicalFile.parentFile ?: return emptyList()
        val catalog =
            if (
                home.name.equals("bin", ignoreCase = true) &&
                    File(home.parentFile, "share/blood/skill").isDirectory
            )
                File(home.parentFile, "share/blood/skill")
            else File(home, "share/skill")
        val sources = listOf("std.sig", "pkg.sig").map { File(catalog, it) }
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
                            Entry(name, line, source, number, path)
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
            Regex(
                """^(?:(?:linear|shareable|extern)\s+)*(?:fn|enum|struct|const|type|service|trait|layer)\s+([\w.]+)"""
            )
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
        val owner = project
        val root = context.containingFile.virtualFile?.manifest()?.parent?.path ?: owner.basePath
        val symbol = entry.qualifiedName
        val line = entry.line
        object : Task.Backgroundable(owner, "Opening $symbol", true) {
                private var definition: LightVirtualFile? = null

                override fun run(indicator: ProgressIndicator) {
                    if (
                        root == null || owner.isDisposed || !TrustedProjects.isProjectTrusted(owner)
                    )
                        return
                    val tools = owner.tools()
                    if (!File(tools.binary()).isFile) return
                    val command =
                        tools
                            .command(root, listOf("--json", "show", symbol))
                            .withEnvironment("BLOOD_OFFLINE", "1")
                            .withCharset(Charsets.UTF_8)
                    val result =
                        try {
                            CapturingProcessHandler(command)
                                .runProcessWithProgressIndicator(indicator, 10000)
                        } catch (_: ExecutionException) {
                            return
                        }
                    indicator.checkCanceled()
                    if (!result.isTimeout && result.exitCode == 0)
                        definition = definitionFile(symbol, result.stdout)
                }

                override fun onSuccess() {
                    if (owner.isDisposed) return
                    val file = definition
                    if (file != null) {
                        OpenFileDescriptor(owner, file, 0).navigate(requestFocus)
                        return
                    }
                    val index =
                        com.intellij.openapi.vfs.LocalFileSystem.getInstance()
                            .refreshAndFindFileByIoFile(source) ?: return
                    OpenFileDescriptor(owner, index, line, 0).navigate(requestFocus)
                }
            }
            .queue()
    }
}

/** Blood reconstructs a declaration from its store. It is not an editable source file. */
internal fun definitionFile(symbol: String, response: String): LightVirtualFile? {
    val data =
        try {
            JsonParser.parseString(response).takeIf { it.isJsonObject }?.asJsonObject ?: return null
        } catch (_: com.google.gson.JsonParseException) {
            return null
        }
    fun field(key: String) =
        data.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    if (data.get("ok") != com.google.gson.JsonPrimitive(true) || field("name") != symbol)
        return null
    val body = field("text")?.takeIf { it.isNotBlank() } ?: return null
    return LightVirtualFile("$symbol.blood", BloodFileType, body.replace("\r\n", "\n")).apply {
        isWritable = false
    }
}

fun NameNode.librarySymbol(): LibrarySymbol? {
    val path = qualifier(this)
    if (path.isEmpty() || path.substringBefore('.') in setOf("self", "this")) return null
    val type = receiverType(VisibleNames(this), path)
    val entry =
        project.libraryMembers(path).firstOrNull { it.name == name && it.source != null }
            ?: project.libraryMembers(standardOwner(type)).firstOrNull {
                it.name == name && it.source != null
            }
            ?: return null
    return LibrarySymbol(this, entry)
}

fun standardOwner(type: String) = if (type == "str") "std.text" else "std." + type

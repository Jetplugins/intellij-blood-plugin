package dev.jetplugins.blood

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.util.indexing.*
import com.intellij.util.io.DataExternalizer
import com.intellij.util.io.EnumeratorStringDescriptor
import com.intellij.util.io.IOUtil
import dev.jetplugins.blood.engine.BloodTypes as T
import dev.jetplugins.blood.engine.editor.BloodDeclarationPresentation
import dev.jetplugins.blood.engine.index.BloodWorkspaceFiles
import dev.jetplugins.blood.engine.resolve.BloodFileModel
import java.io.DataInput
import java.io.DataOutput

/** Completion after a dot must work even when the prefix matches every file in a namespace. */
internal class NamespaceIndex : FileBasedIndexExtension<String, List<NamespaceIndex.Entry>>() {
    class Item(val file: VirtualFile, val entry: Entry)

    data class Entry(
        val name: String,
        val kind: IElementType,
        val isPrivate: Boolean,
        val type: String,
        val parameters: String,
        val hasArguments: Boolean,
        val offset: Int,
    )

    override fun getName() = id

    override fun getVersion() = 1

    override fun getKeyDescriptor() = EnumeratorStringDescriptor.INSTANCE

    override fun getValueExternalizer(): DataExternalizer<List<Entry>> = Values

    override fun dependsOnFileContent() = true

    override fun getInputFilter() = DefaultFileTypeSpecificInputFilter(BloodFileType)

    override fun getIndexer() =
        DataIndexer<String, List<Entry>, FileContent> { input ->
            val file = input.psiFile.expressions() ?: return@DataIndexer emptyMap()
            val entries = mutableMapOf<String, MutableList<Entry>>()
            for (decl in BloodFileModel.headers(file)) {
                ProgressManager.checkCanceled()
                val group = entries.getOrPut(decl.namespace) { mutableListOf() }
                if (decl.ownerSegments.isNotEmpty()) continue
                val element = decl.element
                val identifier = element.nameIdentifier ?: continue
                val fn = decl.kind === T.FN_DECL
                val type = if (fn) element.returnTypeText else element.typeText
                group +=
                    Entry(
                        identifier.text,
                        decl.kind,
                        decl.isPrivate,
                        type?.let(BloodDeclarationPresentation::oneLine).orEmpty(),
                        if (fn) BloodDeclarationPresentation.parametersText(element) else "",
                        fn && element.parameters.isNotEmpty(),
                        identifier.textOffset,
                    )
            }
            entries
        }

    private object Values : DataExternalizer<List<Entry>> {
        // Persist stable debug names, as IntelliJ assigns element type numbers at runtime.
        private val kinds = T.TOP_LEVEL_NAMED_TYPES.associateBy { it.toString() }

        override fun save(out: DataOutput, value: List<Entry>) {
            out.writeInt(value.size)
            for (entry in value) {
                IOUtil.writeUTF(out, entry.name)
                out.writeUTF(entry.kind.toString())
                out.writeBoolean(entry.isPrivate)
                out.writeUTF(entry.type)
                out.writeUTF(entry.parameters)
                out.writeBoolean(entry.hasArguments)
                out.writeInt(entry.offset)
            }
        }

        override fun read(input: DataInput) =
            List(input.readInt()) {
                Entry(
                    IOUtil.readUTF(input),
                    kinds.getValue(input.readUTF()),
                    input.readBoolean(),
                    input.readUTF(),
                    input.readUTF(),
                    input.readBoolean(),
                    input.readInt(),
                )
            }
    }

    companion object {
        private val id = ID.create<String, List<Entry>>("dev.jetplugins.blood.namespaces")

        fun namespaces(project: Project) = FileBasedIndex.getInstance().getAllKeys(id, project)

        fun entries(project: Project, namespace: String): Sequence<Pair<VirtualFile, List<Entry>>> {
            val files = mutableMapOf<VirtualFile, List<Entry>>()
            FileBasedIndex.getInstance()
                .processValues(
                    id,
                    namespace,
                    null,
                    { file, entries ->
                        ProgressManager.checkCanceled()
                        files[file] = entries
                        true
                    },
                    GlobalSearchScope.projectScope(project),
                )
            return BloodWorkspaceFiles.eligibleFiles(project, files.keys).asSequence().map {
                it to files.getValue(it)
            }
        }
    }
}

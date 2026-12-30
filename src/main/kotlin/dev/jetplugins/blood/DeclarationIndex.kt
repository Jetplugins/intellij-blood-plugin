package dev.jetplugins.blood

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.*
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.indexing.*
import com.intellij.util.io.EnumeratorStringDescriptor
import dev.jetplugins.blood.engine.index.BloodWorkspaceFiles
import dev.jetplugins.blood.engine.resolve.BloodProjectIndex
import dev.jetplugins.blood.generated.BloodTypes as T

/** File-local keys only. Never resolve names while constructing an index entry. */
class DeclarationIndex : ScalarIndexExtension<String>() {
    override fun getName() = id

    override fun getKeyDescriptor() = EnumeratorStringDescriptor.INSTANCE

    override fun getVersion() = 4

    override fun dependsOnFileContent() = true

    override fun getInputFilter() = DefaultFileTypeSpecificInputFilter(BloodFileType)

    override fun getIndexer() =
        DataIndexer<String, Void, FileContent> { input ->
            val result = HashMap<String, Void?>()
            // Only top-level items contribute keys. Avoid visiting each identifier in
            // function bodies while the indexer also has the expression tree in memory.
            for (item in input.psiFile.children) {
                ProgressManager.checkCanceled()
                when (item.node.elementType) {
                    T.IMPLEMENTATION ->
                        for (part in item.children.filterIsInstance<NameNode>()) {
                            result[CONFORMANCE_PREFIX + part.name] = null
                        }
                    T.TEST_CASE -> item.bloodTestName()?.let { result[testUrl(it)] = null }
                    T.FUNCTION,
                    T.DECLARATION,
                    T.NAMESPACE_DECL ->
                        for (n in item.children.filterIsInstance<NameNode>()) {
                            val kind = n.kind ?: continue
                            if (n.isLocal) continue
                            result[n.name] = null
                            if (kind in typeKinds) result[TYPE_PREFIX + n.name] = null
                        }
                }
            }
            input.psiFile.expressions()?.let { tree ->
                BloodProjectIndex.index(tree) { key -> result[key] = null }
            }
            @Suppress("UNCHECKED_CAST") (result as Map<String, Void>)
        }

    companion object {
        val id = ID.create<String, Void>("dev.jetplugins.blood.declarations")

        private const val CONFORMANCE_PREFIX = "conformance:"
        private const val TYPE_PREFIX = "type:"

        private fun keys(project: Project, accept: (String) -> Boolean): List<String> {
            if (DumbService.isDumb(project)) return emptyList()
            val matches = mutableListOf<String>()
            FileBasedIndex.getInstance()
                .processAllKeys(
                    id,
                    { key ->
                        ProgressManager.checkCanceled()
                        if (accept(key)) matches += key
                        true
                    },
                    project,
                )
            return matches
        }

        fun names(project: Project, typesOnly: Boolean): Array<String> =
            keys(project) { if (typesOnly) it.startsWith(TYPE_PREFIX) else ':' !in it }
                .map { it.removePrefix(TYPE_PREFIX) }
                .toTypedArray()

        internal fun conformanceFiles(name: NameNode) =
            files(name.project, CONFORMANCE_PREFIX + name.name)

        internal fun files(project: Project, key: String): Sequence<PsiFile> {
            if (DumbService.isDumb(project)) return emptySequence()
            val index = FileBasedIndex.getInstance()
            val files = index.getContainingFiles(id, key, GlobalSearchScope.projectScope(project))
            val manager = PsiManager.getInstance(project)
            return BloodWorkspaceFiles.eligibleFiles(project, files).asSequence().mapNotNull {
                ProgressManager.checkCanceled()
                manager.findFile(it)
            }
        }

        fun named(project: Project, name: String, typesOnly: Boolean = false): List<NameNode> {
            return files(project, if (typesOnly) TYPE_PREFIX + name else name)
                .flatMap { file ->
                    file.declarationsByName()[name].orEmpty().filter {
                        !it.isLocal &&
                            it.ownerBlock() == null &&
                            (!typesOnly || it.kind in typeKinds)
                    }
                }
                .toList()
        }
    }
}

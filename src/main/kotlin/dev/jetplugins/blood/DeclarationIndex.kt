package dev.jetplugins.blood

import com.intellij.openapi.project.*
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.indexing.*
import com.intellij.util.io.EnumeratorStringDescriptor

/** File-local keys only. Never resolve names while constructing an index entry. */
class DeclarationIndex : ScalarIndexExtension<String>() {
    override fun getName() = id

    override fun getKeyDescriptor() = EnumeratorStringDescriptor.INSTANCE

    override fun getVersion() = 3

    override fun dependsOnFileContent() = true

    override fun getInputFilter() = DefaultFileTypeSpecificInputFilter(BloodFileType)

    override fun getIndexer() =
        DataIndexer<String, Void, FileContent> { input ->
            val result = HashMap<String, Void?>()
            PsiTreeUtil.processElements(input.psiFile) { n ->
                n.bloodTestName()?.let { result[testUrl(it)] = null }
                if (n is NameNode && n.kind != null && !n.isLocal && n.ownerBlock() == null) {
                    result[n.name] = null
                    if (n.kind in typeKinds) result[TYPE_PREFIX + n.name] = null
                }
                true
            }
            @Suppress("UNCHECKED_CAST") (result as Map<String, Void>)
        }

    companion object {
        val id = ID.create<String, Void>("dev.jetplugins.blood.declarations")

        private const val TYPE_PREFIX = "type:"

        fun names(project: Project, typesOnly: Boolean): Array<String> {
            if (DumbService.isDumb(project)) return emptyArray()
            return FileBasedIndex.getInstance()
                .getAllKeys(id, project)
                .filter { if (typesOnly) it.startsWith(TYPE_PREFIX) else ':' !in it }
                .map { it.removePrefix(TYPE_PREFIX) }
                .toTypedArray()
        }

        fun named(project: Project, name: String): List<NameNode> {
            if (DumbService.isDumb(project)) return emptyList()
            val files =
                FileBasedIndex.getInstance()
                    .getContainingFiles(id, name, GlobalSearchScope.projectScope(project))
            val manager = PsiManager.getInstance(project)
            return files.flatMap { file ->
                manager.findFile(file)?.declarationsByName()?.get(name).orEmpty().filter {
                    !it.isLocal && it.ownerBlock() == null
                }
            }
        }
    }
}

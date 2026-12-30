package dev.jetplugins.blood

import com.intellij.codeInsight.completion.*
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.*

internal data class GeneratedMembers(
    val scope: String,
    val type: String,
    val code: VirtualFile,
    val offsets: Map<String, Int>,
    val source: VirtualFile?,
    val stamp: Long?,
) {
    fun current(): Boolean {
        val f = source ?: return true
        val manager = com.intellij.openapi.fileEditor.FileDocumentManager.getInstance()
        return f.isValid &&
            f.modificationStamp == stamp &&
            manager.getCachedDocument(f)?.let { manager.isDocumentUnsaved(it) } != true
    }
}

internal val expansions = Key.create<List<GeneratedMembers>>("blood.members")

internal fun BloodContext.indexExpansion(
    symbol: String,
    generated: VirtualFile,
    code: String,
    source: VirtualFile? = null,
) {
    val methods =
        Regex("""\bfn\s+(\w+)\s*(?:<[^>]+>)?\s*\(""")
            .findAll(uiCode(code))
            .groupBy { it.groupValues[1] }
            .mapNotNull { (name, matches) ->
                matches.singleOrNull()?.let { name to it.groups[1]!!.range.first }
            }
            .toMap()
    val info =
        GeneratedMembers(root.path, symbol, generated, methods, source, source?.modificationStamp)
    project.putUserData(
        expansions,
        (listOf(info) +
                project.getUserData(expansions).orEmpty().filter {
                    it.scope != info.scope || it.type != symbol
                })
            .take(24),
    )
}

private fun members(position: PsiElement): GeneratedMembers? {
    val project = position.project
    val cache = project.getUserData(expansions) ?: return null
    val path = qualifier(position)
    if (path.isBlank()) return null
    val f = position.containingFile.originalFile
    val root = f.virtualFile?.manifest()?.parent?.path ?: project.basePath
    val ns = f.ns(position.textOffset)
    return cache.singleOrNull {
        it.current() && it.scope == root && (it.type == path || it.type == "$ns.$path")
    }
}

class GeneratedCompletion : CompletionContributor() {
    override fun fillCompletionVariants(
        parameters: CompletionParameters,
        result: CompletionResultSet,
    ) {
        val entry = members(parameters.position.parent) ?: return
        for (name in entry.offsets.keys) result.addElement(
            LookupElementBuilder.create(name).withTypeText("Generated · " + entry.type)
        )
    }
}

class GeneratedGoto : GotoDeclarationHandler {
    override fun getGotoDeclarationTargets(
        element: PsiElement?,
        offset: Int,
        editor: Editor,
    ): Array<PsiElement>? {
        val place = element?.parent as? NameNode ?: return null
        val entry = members(place) ?: return null
        val loc = entry.offsets[place.text] ?: return null
        if (place.reference?.resolve() != null) return null
        val target =
            PsiManager.getInstance(place.project).findFile(entry.code)?.findElementAt(loc)?.parent
                ?: return null
        return arrayOf(target)
    }
}

package dev.jetplugins.blood

import com.intellij.ide.hierarchy.*
import com.intellij.ide.util.treeView.NodeDescriptor
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.*
import com.intellij.psi.*
import com.intellij.psi.search.*
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.util.*
import com.intellij.util.Processor
import com.intellij.util.QueryExecutor
import dev.jetplugins.blood.generated.BloodTypes as T
import javax.swing.*

/** An explicit implementation associates a concrete type, a trait and its method bodies. */
internal object Conformance {
    private data class Link(val trait: NameNode, val type: NameNode, val body: PsiElement)

    private fun links(project: Project): List<Link> {
        if (DumbService.isDumb(project)) return emptyList()
        return CachedValuesManager.getManager(project).getCachedValue(project) {
            val psi = PsiManager.getInstance(project)
            val links = mutableListOf<Link>()
            for (path in
                FileTypeIndex.getFiles(BloodFileType, GlobalSearchScope.projectScope(project))) {
                com.intellij.openapi.progress.ProgressManager.checkCanceled()
                val file = psi.findFile(path) ?: continue
                for (impl in file.children.filter { it.node.elementType == T.IMPLEMENTATION }) {
                    val names = impl.children.filterIsInstance<NameNode>()
                    val trait =
                        names.firstOrNull { it.nextCode()?.text == "for" }?.target() ?: continue
                    val type = names.lastOrNull()?.target() ?: continue
                    if (trait.kind == "trait" && type.kind in typeKinds)
                        links += Link(trait, type, impl.lastChild)
                }
            }
            CachedValueProvider.Result.create(
                links,
                PsiModificationTracker.MODIFICATION_COUNT,
                com.intellij.openapi.roots.ProjectRootModificationTracker.getInstance(project),
            )
        }
    }

    fun parents(type: NameNode) =
        links(type.project).filter { it.type == type }.map { it.trait }.distinct()

    fun children(trait: NameNode) =
        links(trait.project).filter { it.trait == trait }.map { it.type }.distinct()

    fun implementations(item: NameNode): List<NameNode> {
        if (item.kind == "trait") return children(item)
        if (item.kind != "fn") return emptyList()
        if (item.contract()?.kind == "service") return item.operationGroup().filter { it != item }
        val trait =
            item.ownerBlock()?.prevCode()?.children?.filterIsInstance<NameNode>()?.firstOrNull {
                it.kind == "trait"
            } ?: return emptyList()
        return links(item.project)
            .filter { it.trait == trait }
            .flatMap { link ->
                link.body.containingFile.names().filter {
                    it.kind == "fn" && it.name == item.name && it.ownerBlock() == link.body
                }
            }
    }
}

class ImplementationSearch : QueryExecutor<PsiElement, DefinitionsScopedSearch.SearchParameters> {
    override fun execute(
        parameters: DefinitionsScopedSearch.SearchParameters,
        consumer: Processor<in PsiElement>,
    ): Boolean {
        val target = parameters.element as? NameNode ?: return true
        val results =
            ApplicationManager.getApplication().runReadAction<List<NameNode>> {
                Conformance.implementations(target).filter {
                    PsiSearchScopeUtil.isInScope(parameters.scope, it)
                }
            }
        return results.all { consumer.process(it) }
    }
}

class BloodTypeHierarchy : HierarchyProvider {
    override fun getTarget(context: DataContext): PsiElement? {
        val file = CommonDataKeys.PSI_FILE.getData(context) as? BloodFile ?: return null
        val element =
            CommonDataKeys.PSI_ELEMENT.getData(context)
                ?: CommonDataKeys.EDITOR.getData(context)?.let {
                    file.findElementAt(it.caretModel.offset)
                }
        return element?.target()?.takeIf { it.kind in typeKinds }
    }

    override fun createHierarchyBrowser(target: PsiElement): HierarchyBrowser = TypeBrowser(target)

    override fun browserActivated(browser: HierarchyBrowser) {
        (browser as TypeBrowser).changeView(TypeHierarchyBrowserBase.getTypeHierarchyType())
    }
}

private class TypeBrowser(target: PsiElement) : TypeHierarchyBrowserBase(target.project, target) {
    override fun isInterface(element: PsiElement) = (element as? NameNode)?.kind == "trait"

    override fun canBeDeleted(element: PsiElement?) = false

    override fun getQualifiedName(element: PsiElement?) =
        (element as? NameNode)
            ?.let {
                listOf(it.containingFile.ns(it.textOffset), it.name)
                    .filter(String::isNotBlank)
                    .joinToString(".")
            }
            .orEmpty()

    override fun getElementFromDescriptor(descriptor: HierarchyNodeDescriptor) =
        descriptor.psiElement

    override fun createTrees(trees: MutableMap<in String, in JTree>) =
        createTreeAndSetupCommonActions(trees, "TypeHierarchyPopupMenu")

    override fun isApplicableElement(element: PsiElement) =
        (element as? NameNode)?.kind in typeKinds

    override fun createLegendPanel(): JPanel? = null

    override fun getComparator(): Comparator<NodeDescriptor<*>>? = null

    override fun createHierarchyTreeStructure(
        type: String,
        psiElement: PsiElement,
    ): HierarchyTreeStructure {
        val up =
            type == getSupertypesHierarchyType() ||
                type == getTypeHierarchyType() && !isInterface(psiElement)
        return object :
            HierarchyTreeStructure(
                psiElement.project,
                BloodHierarchyNode(psiElement.project, null, psiElement, true),
            ) {
            override fun buildChildren(descriptor: HierarchyNodeDescriptor): Array<Any> {
                val n = descriptor.psiElement as? NameNode ?: return emptyArray()
                if (
                    generateSequence(descriptor.parentDescriptor) { it.parentDescriptor }
                        .filterIsInstance<HierarchyNodeDescriptor>()
                        .any { it.psiElement == n }
                )
                    return emptyArray()
                val targets = if (up) Conformance.parents(n) else Conformance.children(n)
                return targets
                    .map { BloodHierarchyNode(it.project, descriptor, it, false) }
                    .toTypedArray<Any>()
            }
        }
    }
}

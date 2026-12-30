package dev.jetplugins.blood

import com.intellij.ide.hierarchy.*
import com.intellij.ide.util.treeView.NodeDescriptor
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.*
import dev.jetplugins.blood.generated.BloodTypes as T
import javax.swing.JTree

internal object CallGraph {
    fun owner(place: PsiElement): NameNode? {
        val file = place.containingFile
        val owners =
            CachedValuesManager.getCachedValue(file) {
                val functions =
                    file
                        .names()
                        .asSequence()
                        .filter { it.kind == "fn" }
                        .mapNotNull { fn -> fn.body()?.let { it to fn } }
                        .toMap()
                CachedValueProvider.Result.create(functions, file)
            }
        return generateSequence(place) { it.parent }.firstNotNullOfOrNull { owners[it] }
    }

    fun callers(target: PsiElement) =
        ReferencesSearch.search(target)
            .asSequence()
            .map { it.element }
            .filter { it.nextCode()?.node?.elementType == T.ARGUMENTS }
            .mapNotNull(::owner)
            .distinct()
            .toList()

    fun callees(target: PsiElement): List<NameNode> {
        val range = (target as? NameNode)?.body()?.textRange ?: return emptyList()
        return target.containingFile
            .names()
            .filter {
                range.contains(it.textRange) && it.nextCode()?.node?.elementType == T.ARGUMENTS
            }
            .mapNotNull { it.target() }
            .filter { it.kind == "fn" }
            .distinct()
    }

    fun label(target: PsiElement) = target.text + "  ·  " + target.containingFile.name
}

class BloodCallHierarchyProvider : HierarchyProvider {
    override fun getTarget(context: DataContext): PsiElement? {
        val file = CommonDataKeys.PSI_FILE.getData(context) as? BloodFile ?: return null
        val at =
            CommonDataKeys.PSI_ELEMENT.getData(context)
                ?: CommonDataKeys.EDITOR.getData(context)?.let {
                    file.findElementAt(it.caretModel.offset)
                }
                ?: return null
        return at.target()?.takeIf { it.kind == "fn" } ?: CallGraph.owner(at)
    }

    override fun createHierarchyBrowser(target: PsiElement): HierarchyBrowser = CallBrowser(target)

    override fun browserActivated(browser: HierarchyBrowser) {
        (browser as CallBrowser).changeView(CallHierarchyBrowserBase.getCallerType())
    }
}

private class CallBrowser(target: PsiElement) : CallHierarchyBrowserBase(target.project, target) {
    override fun createTrees(trees: MutableMap<in String, in JTree>) {
        trees[getCallerType()] = createTree(false)
        trees[getCalleeType()] = createTree(false)
    }

    override fun getElementFromDescriptor(descriptor: HierarchyNodeDescriptor) =
        descriptor.psiElement

    override fun isApplicableElement(element: PsiElement) = (element as? NameNode)?.kind == "fn"

    override fun getComparator(): Comparator<NodeDescriptor<*>>? = null

    override fun createHierarchyTreeStructure(
        type: String,
        psiElement: PsiElement,
    ): HierarchyTreeStructure = CallTree(psiElement, type == getCallerType())
}

internal class BloodHierarchyNode(
    project: Project,
    parent: HierarchyNodeDescriptor?,
    target: PsiElement,
    base: Boolean,
) : HierarchyNodeDescriptor(project, parent, target, base) {
    override fun update(): Boolean {
        super.update()
        val target = psiElement ?: return false
        myName = CallGraph.label(target)
        myHighlightedText = com.intellij.openapi.roots.ui.util.CompositeAppearance()
        myHighlightedText.ending.addText(myName)
        installIcon(BloodFileType.icon, true)
        return true
    }
}

private class CallTree(target: PsiElement, private val callers: Boolean) :
    HierarchyTreeStructure(target.project, BloodHierarchyNode(target.project, null, target, true)) {
    override fun buildChildren(descriptor: HierarchyNodeDescriptor): Array<Any> {
        val target = descriptor.psiElement ?: return emptyArray()
        if (
            generateSequence(descriptor.parentDescriptor) { it.parentDescriptor }
                .filterIsInstance<HierarchyNodeDescriptor>()
                .any { it.psiElement == target }
        )
            return emptyArray()
        val next = if (callers) CallGraph.callers(target) else CallGraph.callees(target)
        return next
            .map { BloodHierarchyNode(target.project, descriptor, it, false) }
            .toTypedArray<Any>()
    }
}

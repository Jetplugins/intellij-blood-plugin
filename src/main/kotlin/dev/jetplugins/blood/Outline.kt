package dev.jetplugins.blood

import com.intellij.icons.AllIcons.Nodes
import com.intellij.ide.structureView.*
import com.intellij.ide.structureView.impl.common.PsiTreeElementBase
import com.intellij.lang.*
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.*
import com.intellij.psi.*
import com.intellij.ui.breadcrumbs.BreadcrumbsProvider
import dev.jetplugins.blood.generated.BloodTypes as T

private fun PsiElement.title(): String? =
    when (node?.elementType) {
        T.FUNCTION -> text.substringBefore('(').removePrefix("fn ")
        T.DECLARATION -> if (firstChild.text in setOf("let", "for")) null else text
        T.IMPLEMENTATION -> text.substringBefore('{').trim()
        T.TEST_CASE -> text.substringBefore('{').trim()
        T.NAMESPACE_DECL -> text
        else -> null
    }

private fun PsiElement.heading(): PsiElement? {
    if (title() != null) return this
    if (
        node?.elementType != T.BLOCK ||
            parent.node.elementType in setOf(T.TEST_CASE, T.IMPLEMENTATION)
    )
        return null
    val body = this
    return generateSequence(prevCode()) { it.prevCode() }
        .takeWhile { it.text !in listOf(";", "=") }
        .firstOrNull { it.title() != null }
        ?.takeIf { decl ->
            decl.children.filterIsInstance<NameNode>().firstOrNull { it.kind != null }?.body() ==
                body
        }
}

class BloodCrumbs : BreadcrumbsProvider {
    override fun getLanguages() = arrayOf<Language>(Blood)

    override fun acceptElement(element: PsiElement) =
        element.language == Blood && element.heading() != null

    override fun getElementInfo(element: PsiElement) = element.heading()?.title().orEmpty()
}

internal class OutlineNode(element: PsiElement) : PsiTreeElementBase<PsiElement>(element) {
    override fun getPresentableText(): String? =
        when (val item = element) {
            is PsiFile -> item.name
            is NameNode -> item.name
            else -> item?.title()
        }

    override fun getIcon(open: Boolean): javax.swing.Icon =
        when (val item = element) {
            is NameNode -> Nodes.Field
            else ->
                when (item?.node?.elementType) {
                    T.NAMESPACE_DECL -> Nodes.Package
                    T.IMPLEMENTATION -> Nodes.Method
                    T.TEST_CASE -> Nodes.Test
                    T.FUNCTION -> Nodes.Function
                    T.DECLARATION ->
                        when (item?.firstChild?.text) {
                            "service",
                            "trait" -> Nodes.Interface
                            "enum" -> Nodes.Enum
                            "const" -> Nodes.Property
                            else -> Nodes.Class
                        }
                    else -> BloodFileType.icon
                }
        }

    override fun getLocationString(): String? {
        val item = element ?: return null
        val detail =
            when {
                item is NameNode && item.kind == "field" ->
                    MemberTypes.read(item.nextCode()?.nextCode())
                item.node.elementType == T.FUNCTION -> {
                    val fn =
                        item.children.filterIsInstance<NameNode>().firstOrNull { it.kind == "fn" }
                            ?: return null
                    val args =
                        item.children
                            .firstOrNull { it.node.elementType == T.ARGUMENTS }
                            ?.text
                            .orEmpty()
                    args + MemberTypes.result(fn)?.let { " → $it" }.orEmpty()
                }
                else -> null
            } ?: return null
        val line = detail.replace(Regex("""\s+"""), " ")
        return if (line.length <= 72) line else line.take(71) + "…"
    }

    override fun getChildrenBase(): Collection<StructureViewTreeElement> {
        val root = element ?: return emptyList()
        val container =
            when {
                root is PsiFile -> root
                root.node.elementType == T.IMPLEMENTATION -> root.lastChild
                root.node.elementType == T.DECLARATION ->
                    root.children.filterIsInstance<NameNode>().firstOrNull()?.body()
                else -> null
            } ?: return emptyList()
        return container.children
            .filter {
                it.title() != null || (it is NameNode && it.kind in setOf("field", "variant"))
            }
            .map(::OutlineNode)
    }
}

class OutlineFactory : PsiStructureViewFactory, DumbAware {
    override fun getStructureViewBuilder(psiFile: PsiFile) =
        object : TreeBasedStructureViewBuilder() {
            override fun createStructureViewModel(editor: Editor?) =
                StructureViewModelBase(psiFile, editor, OutlineNode(psiFile))

            override fun isRootNodeShown() = false
        }
}

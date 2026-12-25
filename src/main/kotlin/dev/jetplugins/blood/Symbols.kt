package dev.jetplugins.blood

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.lang.cacheBuilder.DefaultWordsScanner
import com.intellij.lang.findUsages.FindUsagesProvider
import com.intellij.navigation.*
import com.intellij.openapi.project.*
import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.search.*
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.*
import dev.jetplugins.blood.generated.BloodTypes as T

val typeKinds = setOf("struct", "enum", "trait", "type")

fun PsiElement.nextCode() = PsiTreeUtil.skipWhitespacesAndCommentsForward(this)

fun PsiElement.prevCode() = PsiTreeUtil.skipWhitespacesAndCommentsBackward(this)

fun PsiElement.ownerBlock() =
    generateSequence(parent) { it.parent }.firstOrNull { it.node?.elementType == T.BLOCK }

abstract class NameNode(node: ASTNode) : ASTWrapperPsiElement(node), PsiNameIdentifierOwner {
    val kind: String?
        get() =
            when {
                node.elementType == T.BINDING -> parent.firstChild.text
                parent.node.elementType == T.ARGUMENTS &&
                    parent.parent.node.elementType == T.FUNCTION &&
                    nextCode()?.text == ":" -> "parameter"
                parent.node.elementType == T.BLOCK &&
                    parent.prevCode()?.firstChild?.text == "struct" &&
                    nextCode()?.text == ":" -> "field"
                else -> null
            }

    val isLocal
        get() = kind in setOf("let", "for", "parameter")

    override fun getName() = text

    override fun getNameIdentifier() = firstChild

    override fun setName(name: String): PsiElement {
        require(Regex("[A-Za-z_][A-Za-z_0-9]*").matches(name) && name !in keywords)
        val file =
            PsiFileFactory.getInstance(project)
                .createFileFromText("rename.blood", BloodFileType, name)
        firstChild.replace(file.firstChild.firstChild)
        return this
    }

    override fun getReference(): PsiReference? =
        if (kind != null) null
        else
            object : PsiReferenceBase<NameNode>(this, TextRange(0, textLength)) {
                override fun resolve() = ScopeResolver.resolve(element)

                override fun handleElementRename(newElementName: String) =
                    element.setName(newElementName)
            }

    override fun delete() {
        if (kind == "let") {
            val range =
                deletableRange(this)
                    ?: throw com.intellij.util.IncorrectOperationException(
                        "This binding cannot be safely removed"
                    )
            val doc = PsiDocumentManager.getInstance(project).getDocument(containingFile) ?: return
            doc.deleteString(range.startOffset, range.endOffset)
            PsiDocumentManager.getInstance(project).commitDocument(doc)
        } else super.delete()
    }

    override fun getPresentation() =
        object : ItemPresentation {
            override fun getPresentableText() = name

            override fun getLocationString() = containingFile.name

            override fun getIcon(unused: Boolean) = BloodFileType.icon
        }
}

fun PsiFile.names(): List<NameNode> =
    CachedValuesManager.getCachedValue(this) {
        CachedValueProvider.Result.create(
            PsiTreeUtil.findChildrenOfType(this, NameNode::class.java).toList(),
            this,
        )
    }

fun PsiFile.ns(offset: Int) =
    names()
        .lastOrNull { it.textOffset <= offset && it.kind == "namespace" }
        ?.parent
        ?.text
        ?.substringAfter("namespace")
        ?.trim()
        .orEmpty()

fun NameNode.signature() =
    containingFile.text
        .substring(parent.textOffset)
        .substringBefore('\n')
        .substringBefore("{")
        .trim()

fun NameNode.privateItem() = parent.prevCode()?.text == "priv"

fun NameNode.scope(): PsiElement? {
    if (kind == "parameter") {
        var next = parent.parent.nextCode()
        while (
            next != null && next.node.elementType != T.BLOCK && next.node.elementType != T.FUNCTION
        ) next = next.nextCode()
        while (next?.prevCode()?.text in listOf("needs", "fails", "from", "ensures")) next =
            next?.nextCode()
        return next
    }
    if (kind == "for")
        return generateSequence(parent.nextCode()) { it.nextCode() }
            .firstOrNull { it.node?.elementType == T.BLOCK }
    return ownerBlock()
}

object ScopeResolver {
    fun globals(project: Project): List<NameNode> {
        if (DumbService.isDumb(project)) return emptyList()
        return CachedValuesManager.getManager(project).getCachedValue(project) {
            val manager = PsiManager.getInstance(project)
            val names =
                FileTypeIndex.getFiles(BloodFileType, GlobalSearchScope.projectScope(project))
                    .flatMap { file ->
                        manager.findFile(file)?.names().orEmpty().filter {
                            it.kind != null && !it.isLocal && it.ownerBlock() == null
                        }
                    }
            CachedValueProvider.Result.create(
                names,
                PsiModificationTracker.MODIFICATION_COUNT,
                com.intellij.openapi.roots.ProjectRootModificationTracker.getInstance(project),
            )
        }
    }

    fun visible(place: PsiElement): List<NameNode> {
        val file = place.containingFile
        val ns = file.ns(place.textOffset)
        val local =
            file
                .names()
                .filter { n ->
                    n.kind != null &&
                        (!n.isLocal || n.textOffset < place.textOffset) &&
                        (n.scope()?.let { PsiTreeUtil.isAncestor(it, place, false) } ?: !n.isLocal)
                }
                .sortedByDescending { it.textOffset }
        return local +
            globals(place.project).filter {
                it.containingFile != file.originalFile &&
                    (!it.privateItem() || it.containingFile.ns(it.textOffset) == ns)
            }
    }

    fun resolve(n: NameNode): NameNode? {
        val file = n.containingFile
        val prefix = qualifier(n).ifEmpty { null }
        val matches = visible(n).filter { it.name == n.name }
        if (prefix == null) {
            matches
                .firstOrNull { it.isLocal }
                ?.let {
                    return it
                }
            return matches.singleOrNull {
                it.containingFile.ns(it.textOffset) == file.ns(n.textOffset) ||
                    it.kind == "namespace"
            }
        }
        val receiver =
            visible(n).firstOrNull { it.name == prefix && it.kind in listOf("parameter", "let") }
        val type =
            receiver?.let {
                (if (it.kind == "let") it.parent else it)
                    .nextCode()
                    ?.takeIf { it.text == ":" }
                    ?.nextCode()
                    ?.text
            } ?: prefix
        run {
            val struct = visible(n).singleOrNull { it.kind == "struct" && it.name == type }
            struct
                ?.parent
                ?.nextCode()
                ?.children
                ?.filterIsInstance<NameNode>()
                ?.singleOrNull { it.name == n.name && it.kind == "field" }
                ?.let {
                    return it
                }
        }
        return matches.singleOrNull {
            it.containingFile.ns(it.textOffset) == prefix || it.parent.text.startsWith("fn $type.")
        }
    }
}

class Usages : FindUsagesProvider {
    override fun getWordsScanner() =
        DefaultWordsScanner(
            BloodLexer(),
            TokenSet.create(T.ID),
            TokenSet.create(Types.comment),
            TokenSet.create(T.STRING),
        )

    override fun canFindUsagesFor(psiElement: PsiElement) =
        psiElement is NameNode && psiElement.kind != null

    override fun getHelpId(psiElement: PsiElement): String? = null

    override fun getType(element: PsiElement) = (element as? NameNode)?.kind ?: "symbol"

    override fun getDescriptiveName(element: PsiElement) = element.text

    override fun getNodeText(element: PsiElement, useFullName: Boolean) = element.text
}

open class Symbols : ChooseByNameContributor {
    open fun accept(n: NameNode) = true

    override fun getNames(project: Project, includeNonProjectItems: Boolean) =
        ScopeResolver.globals(project).filter(::accept).map { it.name }.distinct().toTypedArray()

    override fun getItemsByName(
        name: String,
        pattern: String,
        project: Project,
        includeNonProjectItems: Boolean,
    ): Array<NavigationItem> =
        ScopeResolver.globals(project).filter { it.name == name && accept(it) }.toTypedArray()
}

class Classes : Symbols() {
    override fun accept(n: NameNode) = n.kind in typeKinds
}

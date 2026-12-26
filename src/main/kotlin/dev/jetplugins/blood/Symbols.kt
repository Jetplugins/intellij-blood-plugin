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

val typeKinds = setOf("struct", "enum", "trait", "type", "service", "layer")

fun PsiElement.nextCode() = PsiTreeUtil.skipWhitespacesAndCommentsForward(this)

fun PsiElement.prevCode() = PsiTreeUtil.skipWhitespacesAndCommentsBackward(this)

fun PsiElement.ownerBlock() =
    generateSequence(parent) { it.parent }.firstOrNull { it.node?.elementType == T.BLOCK }

abstract class NameNode(node: ASTNode) : ASTWrapperPsiElement(node), PsiNameIdentifierOwner {
    val kind: String?
        get() =
            when {
                node.elementType == T.BINDING -> parent.firstChild.text
                parent.node.elementType == T.CLOSURE_ARGS && name != "_" -> "closure parameter"
                parent.node.elementType == T.GENERIC_PARAMS &&
                    parent.parent.node.elementType in setOf(T.FUNCTION, T.DECLARATION) &&
                    prevCode()?.text in setOf("<", ",") -> "type parameter"
                parent.node.elementType == T.ARGUMENTS &&
                    name != "_" &&
                    parent.prevCode()?.prevCode()?.text == "." &&
                    generateSequence(parent.prevCode()?.prevCode()) { it.prevCode() }
                        .take(6)
                        .takeWhile { it is NameNode || it.text == "." || it.text == "is" }
                        .any { it.text == "is" } -> "pattern"
                parent.node.elementType == T.ARGUMENTS &&
                    parent.parent.node.elementType == T.FUNCTION &&
                    nextCode()?.text == ":" -> "parameter"
                parent.node.elementType == T.BLOCK &&
                    parent.prevCode()?.firstChild?.text == "struct" &&
                    nextCode()?.text == ":" -> "field"
                parent.node.elementType == T.BLOCK &&
                    parent.prevCode()?.firstChild?.text == "enum" &&
                    prevCode()?.text in setOf("{", ",") -> "variant"
                else -> null
            }

    val isLocal
        get() =
            kind in
                setOf("let", "for", "parameter", "closure parameter", "type parameter", "pattern")

    override fun getName() = text

    override fun getNameIdentifier() = firstChild

    override fun setName(name: String): PsiElement {
        require(valid(name))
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
                override fun resolve(): PsiElement? =
                    ScopeResolver.resolve(element) ?: element.librarySymbol()

                override fun handleElementRename(newElementName: String) =
                    if (element.shorthand() && MemberTypes.field(element) != null)
                        element.expandLabel(element.name, newElementName)
                    else element.setName(newElementName)
            }

    override fun getReferences(): Array<PsiReference> {
        val ordinary = reference ?: return emptyArray()
        if (!shorthand() || MemberTypes.field(this) == null) return arrayOf(ordinary)
        return arrayOf(
            ordinary,
            object : PsiReferenceBase<NameNode>(this, TextRange(0, textLength)) {
                override fun resolve() = MemberTypes.field(element)

                override fun handleElementRename(newElementName: String) =
                    element.expandLabel(newElementName, element.name)
            },
        )
    }

    override fun delete() {
        if (
            kind == "field" ||
                kind == "parameter" ||
                kind == "fn" && parent.children.filterIsInstance<NameNode>().size > 1
        ) {
            val edits =
                safeRemoval()
                    ?: throw com.intellij.util.IncorrectOperationException(
                        "Declaration is still in use"
                    )
            val manager = PsiDocumentManager.getInstance(project)
            val document = manager.getDocument(containingFile) ?: return
            for (edit in edits.sortedByDescending { it.range.startOffset }) document.replaceString(
                edit.range.startOffset,
                edit.range.endOffset,
                edit.replacement,
            )
            manager.commitDocument(document)
            return
        }
        if (kind == "let" || kind == "fn" || kind in typeKinds || kind == "const") {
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

internal fun PsiFile.declarationsByName() =
    com.intellij.psi.util.CachedValuesManager.getCachedValue(this) {
        com.intellij.psi.util.CachedValueProvider.Result.create(
            names().filter { it.kind != null }.groupBy { it.name },
            this,
        )
    }

private fun PsiFile.namespaceBindings() =
    CachedValuesManager.getCachedValue(this) {
        CachedValueProvider.Result.create(names().filter { it.kind == "namespace" }, this)
    }

fun PsiFile.ns(offset: Int) =
    namespaceBindings()
        .lastOrNull { it.textOffset <= offset }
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
    if (kind == "pattern") return parent.nextCode()?.takeIf { it.node.elementType == T.BLOCK }
    if (kind == "type parameter")
        return parent.parent.children
            .filterIsInstance<NameNode>()
            .firstOrNull { it.kind != null }
            ?.body()
    if (kind == "parameter")
        return parent.parent.children
            .filterIsInstance<NameNode>()
            .firstOrNull { it.kind == "fn" }
            ?.body()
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

    fun visible(place: PsiElement, lookup: String? = null): List<NameNode> {
        val file = place.containingFile
        val ns = file.ns(place.textOffset)
        val local =
            (if (lookup == null) file.declarationsByName().values.flatten()
                else file.declarationsByName()[lookup].orEmpty())
                .filter { n ->
                    n.kind != null &&
                        (!n.isLocal || n.textOffset < place.textOffset) &&
                        n.visibleFrom(place)
                }
                .sortedByDescending { it.textOffset }
        return local +
            (if (lookup == null) globals(place.project)
                else DeclarationIndex.named(place.project, lookup))
                .filter {
                    it.containingFile != file.originalFile &&
                        (!it.privateItem() ||
                            (it.containingFile.ns(it.textOffset) == ns &&
                                it.containingFile.virtualFile?.manifest() ==
                                    file.originalFile.virtualFile?.manifest() &&
                                (it.kind != "fn" ||
                                    it.parent.children.filterIsInstance<NameNode>().size == 1)))
                }
    }

    fun resolve(n: NameNode): NameNode? {
        val file = n.containingFile
        if (n.prevCode()?.text == "." || n.nextCode()?.text == ":")
            file.expressionTarget(n.textOffset)?.let { if (it.kind != null) return it }
        if (n.nextCode()?.text == ":")
            MemberTypes.field(n)?.let {
                return it
            }
        val prefix = qualifier(n).ifEmpty { null }
        if (n.prevCode()?.text == "." && n.parent.node.elementType != T.IMPLEMENTATION) {
            val names = visible(n)
            val type = MemberTypes.receiver(n, names)
            if (type != null)
                MemberTypes.member(names, type, n.name)?.let {
                    return it
                }
            if (prefix == null) return null
        }
        val matches = visible(n, n.name).filter { it.name == n.name }
        if (prefix == null) {
            matches
                .firstOrNull { it.isLocal }
                ?.let {
                    return it
                }
            return matches.singleOrNull {
                it.kind !in setOf("field", "variant") &&
                    it.ownerBlock() == null &&
                    (it.kind == "namespace" ||
                        it.containingFile.ns(it.textOffset) == file.ns(n.textOffset) &&
                            (it.kind != "fn" ||
                                it.parent.children.filterIsInstance<NameNode>().size == 1))
            }
        }
        if (matches.isEmpty()) return null
        val type = receiverType(visible(n), prefix)
        return matches.singleOrNull {
            (it.containingFile.ns(it.textOffset) == prefix &&
                (!it.privateItem() || it.containingFile == file.originalFile)) ||
                it.parent.text.startsWith("fn $type.")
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
        DeclarationIndex.names(project, this is Classes)

    override fun getItemsByName(
        name: String,
        pattern: String,
        project: Project,
        includeNonProjectItems: Boolean,
    ): Array<NavigationItem> = DeclarationIndex.named(project, name).filter(::accept).toTypedArray()
}

class Classes : Symbols() {
    override fun accept(n: NameNode) = n.kind in typeKinds
}

fun receiverType(visible: List<NameNode>, path: String): String {
    val receiver =
        visible.firstOrNull { it.isLocal && it.name == path.substringBefore('.') } ?: return path
    val marker = (if (receiver.kind == "let") receiver.parent else receiver).nextCode()
    val value = marker?.nextCode() ?: return path
    var type =
        when {
            marker.text == ":" -> value.text
            marker.text != "=" -> return path
            value.node.elementType == T.PATH_LITERAL -> "str"
            value.nextCode()?.node?.elementType == T.ARGUMENTS ->
                visible
                    .singleOrNull { it.kind == "fn" && it.name == value.text }
                    ?.parent
                    ?.nextCode()
                    ?.takeIf { it.text == "->" }
                    ?.nextCode()
                    ?.text ?: return path
            else -> value.text
        }
    for (part in path.split('.').drop(1)) {
        val struct = visible.singleOrNull { it.kind == "struct" && it.name == type } ?: return path
        type =
            struct
                .body()
                ?.children
                ?.filterIsInstance<NameNode>()
                ?.firstOrNull { it.kind == "field" && it.name == part }
                ?.nextCode()
                ?.nextCode()
                ?.text ?: return path
    }
    return type
}

private fun NameNode.visibleFrom(place: PsiElement): Boolean {
    if (kind == "type parameter") {
        val decl = parent.parent
        if (PsiTreeUtil.isAncestor(decl, place, false)) return true
        val body = scope() ?: return false
        return place.textOffset in decl.textOffset until body.textRange.endOffset
    }
    return scope()?.let { PsiTreeUtil.isAncestor(it, place, false) } ?: !isLocal
}

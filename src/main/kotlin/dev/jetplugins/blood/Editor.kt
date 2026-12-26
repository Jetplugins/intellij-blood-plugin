package dev.jetplugins.blood

import com.intellij.codeInsight.completion.*
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.lang.*
import com.intellij.lang.annotation.*
import com.intellij.lang.documentation.AbstractDocumentationProvider
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.*
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.patterns.PlatformPatterns
import com.intellij.psi.*
import com.intellij.psi.tree.IElementType
import com.intellij.util.ProcessingContext
import dev.jetplugins.blood.generated.BloodTypes as T

class BloodHighlighting : SyntaxHighlighterBase() {
    override fun getHighlightingLexer() = BloodLexer()

    override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> =
        pack(
            when (tokenType) {
                T.NUMBER -> C.NUMBER
                T.STRING -> C.STRING
                T.AT -> C.METADATA
                Types.comment -> C.LINE_COMMENT
                T.LB,
                T.RB -> C.BRACES
                T.LS,
                T.RS -> C.BRACKETS
                T.LP,
                T.RP -> C.PARENTHESES
                T.OPERATOR,
                T.LT,
                T.GT,
                T.FAT_ARROW -> C.OPERATION_SIGN
                T.COMMA -> C.COMMA
                T.DOT -> C.DOT
                TokenType.BAD_CHARACTER ->
                    com.intellij.openapi.editor.colors.CodeInsightColors.ERRORS_ATTRIBUTES
                else ->
                    if (tokenType == T.KEYWORD || tokenType.toString() in keywords) C.KEYWORD
                    else null
            }
        )
}

class HighlightFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?) =
        BloodHighlighting()
}

class Semantic : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element is ManifestString && element.textContains('$')) {
            for (ref in element.interpolations()) {
                if (ref.resolve() != null)
                    holder
                        .newSilentAnnotation(HighlightSeverity.INFORMATION)
                        .range(ref.rangeInElement.shiftRight(element.textOffset))
                        .textAttributes(C.LOCAL_VARIABLE)
                        .create()
            }
        }
        if (element !is NameNode) return
        val kind = element.kind ?: (element.reference?.resolve() as? NameNode)?.kind
        val color =
            when {
                element.parent.node.elementType == T.ATTRIBUTE -> C.METADATA
                kind == "type parameter" -> C.CLASS_NAME
                kind in typeKinds || element.text in primitives -> C.CLASS_NAME
                kind == "fn" && element.kind != null -> C.FUNCTION_DECLARATION
                kind == "fn" || element.nextCode()?.node?.elementType == T.ARGUMENTS ->
                    C.FUNCTION_CALL
                kind == "namespace" -> C.STATIC_FIELD
                kind in listOf("parameter", "closure parameter", "pattern") -> C.PARAMETER
                kind == "const" -> C.CONSTANT
                kind == "field" || element.prevCode()?.text == "." -> C.INSTANCE_FIELD
                kind != null -> C.LOCAL_VARIABLE
                else -> return
            }
        holder.newSilentAnnotation(HighlightSeverity.INFORMATION).textAttributes(color).create()
    }
}

class Completion : CompletionContributor() {
    init {
        extend(
            CompletionType.BASIC,
            PlatformPatterns.psiElement(T.ID),
            object : CompletionProvider<CompletionParameters>() {
                override fun addCompletions(
                    parameters: CompletionParameters,
                    context: ProcessingContext,
                    result: CompletionResultSet,
                ) {
                    val place = parameters.position.parent
                    val member = place.prevCode()?.text == "."
                    if (!member)
                        for (s in keywords + primitives) result.addElement(
                            LookupElementBuilder.create(s).bold()
                        )
                    val path = qualifier(place)
                    val visible = ScopeResolver.visible(place)
                    val type = receiverType(visible, path)
                    val members =
                        place.project.libraryMembers(path).ifEmpty {
                            if (type != path || type in primitives)
                                place.project.libraryMembers(standardOwner(type))
                            else emptyList()
                        }
                    for (entry in members) {
                        result.addElement(
                            LookupElementBuilder.create(entry.name)
                                .withIcon(BloodFileType.icon)
                                .withTailText("  " + entry.signature.take(100), true)
                        )
                    }
                    if (member && members.isNotEmpty()) return
                    val fields =
                        if (member)
                            visible
                                .filter { it.kind == "struct" && it.name == type }
                                .flatMap {
                                    it.parent
                                        .nextCode()
                                        ?.children
                                        .orEmpty()
                                        .filterIsInstance<NameNode>()
                                        .filter { it.kind == "field" }
                                }
                        else emptyList()
                    for (n in (visible + fields).distinctBy { it.name }) {
                        if (
                            n.text.contains(CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED) ||
                                member &&
                                    n.kind != "field" &&
                                    n.containingFile.ns(n.textOffset) != path &&
                                    !n.parent.text.startsWith("fn $type.")
                        )
                            continue
                        result.addElement(
                            LookupElementBuilder.create(n, n.name)
                                .withIcon(BloodFileType.icon)
                                .withTypeText(n.kind, true)
                                .withTailText(
                                    if (n.kind == "fn") n.parent.text.substringAfter(n.name)
                                    else "",
                                    true,
                                )
                        )
                    }
                }
            },
        )
    }
}

class Documentation : AbstractDocumentationProvider() {
    override fun generateDoc(element: PsiElement, originalElement: PsiElement?): String? {
        val symbol =
            when (element) {
                is LibrarySymbol -> element
                is NameNode -> element.librarySymbol()
                else -> null
            }
        if (symbol != null)
            return "<pre>" +
                com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(
                    symbol.entry.signature
                ) +
                "</pre><p>Blood · " +
                symbol.entry.source?.name +
                "</p>"
        val n = element as? NameNode ?: return null
        val docs =
            n.containingFile.text
                .take(n.parent.textOffset)
                .substringBeforeLast('\n', "")
                .lines()
                .takeLastWhile { it.trimStart().startsWith("///") }
                .joinToString(" ") { it.substringAfter("///") }
        fun escape(s: String) = com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(s)
        return "<pre>" + escape(n.signature()) + "</pre>" + escape(docs)
    }
}

class Comments : Commenter {
    override fun getLineCommentPrefix() = "//"

    override fun getBlockCommentPrefix(): String? = null

    override fun getBlockCommentSuffix(): String? = null

    override fun getCommentedBlockCommentPrefix(): String? = null

    override fun getCommentedBlockCommentSuffix(): String? = null
}

class Braces : PairedBraceMatcher {
    override fun getPairs() =
        arrayOf(
            BracePair(T.LB, T.RB, true),
            BracePair(T.LP, T.RP, false),
            BracePair(T.LS, T.RS, false),
        )

    override fun isPairedBracesAllowedBeforeType(
        lbraceType: IElementType,
        contextType: IElementType?,
    ) = true

    override fun getCodeConstructStart(file: PsiFile, openingBraceOffset: Int) = openingBraceOffset
}

class Folding :
    com.intellij.lang.folding.FoldingBuilderEx(), com.intellij.openapi.project.DumbAware {
    override fun buildFoldRegions(
        root: PsiElement,
        document: com.intellij.openapi.editor.Document,
        quick: Boolean,
    ): Array<com.intellij.lang.folding.FoldingDescriptor> {
        val regions = mutableListOf<com.intellij.lang.folding.FoldingDescriptor>()
        root.accept(
            object : PsiRecursiveElementWalkingVisitor() {
                override fun visitElement(element: PsiElement) {
                    if (
                        element.node.elementType in setOf(T.BLOCK, T.ARRAY, T.ARGUMENTS) &&
                            element.textLength > 2
                    ) {
                        val range = element.textRange
                        if (
                            range.endOffset <= document.textLength &&
                                document.getLineNumber(range.startOffset) <
                                    document.getLineNumber(range.endOffset - 1)
                        ) {
                            regions +=
                                com.intellij.lang.folding.FoldingDescriptor(element.node, range)
                        }
                    }
                    super.visitElement(element)
                }
            }
        )
        return regions.toTypedArray()
    }

    override fun getPlaceholderText(node: ASTNode) =
        when (node.elementType) {
            T.ARRAY -> "[…]"
            T.ARGUMENTS -> "(…)"
            else -> "{…}"
        }

    override fun isCollapsedByDefault(node: ASTNode) = false
}

package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VFileProperty
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.*

/** Blood interpolation. An escaped dollar pair and raw / byte strings are literal text. */
internal fun ManifestString.interpolations(): List<PsiReference> {
    val source = text
    if (!source.startsWith('"') || '$' !in source) return emptyList()
    val tree = containingFile.expressions()
    val start = textOffset
    val parsed =
        if (tree == null) StringScan(source).apply { quoted(0) }.identifiers
        else
            com.intellij.psi.util.PsiTreeUtil.findChildrenOfType(
                    generateSequence(tree.node.findLeafElementAt(start)?.psi) { it.parent }
                        .firstOrNull { it.textRange == textRange } ?: tree,
                    dev.jetplugins.blood.engine.psi.BloodReferenceExprImpl::class.java,
                )
                .filter { this.textRange.contains(it.textRange) }
                .map { it.textRange.shiftLeft(start) }
    val ranges = parsed.ifEmpty { StringScan(source).apply { quoted(0) }.identifiers }
    return ranges.map { range ->
        val name = range.substring(source)
        object : PsiReferenceBase<ManifestString>(this, range, true) {
            override fun resolve(): PsiElement? {
                element.containingFile
                    .expressionTarget(element.textOffset + range.startOffset)
                    ?.let {
                        return it
                    }
                val visible = ScopeResolver.visible(element, name).filter { it.name == name }
                return visible.firstOrNull { it.isLocal }
                    ?: visible.singleOrNull {
                        it.containingFile.ns(it.textOffset) ==
                            element.containingFile.ns(element.textOffset)
                    }
            }

            override fun handleElementRename(newElementName: String): PsiElement {
                require(valid(newElementName))
                val bare = element.text.getOrNull(rangeInElement.startOffset - 1) == '$'
                val replacementText =
                    if (bare && newElementName.startsWith("r#")) "{$newElementName}"
                    else newElementName
                val next =
                    element.text.replaceRange(
                        rangeInElement.startOffset,
                        rangeInElement.endOffset,
                        replacementText,
                    )
                val replacement =
                    PsiFileFactory.getInstance(element.project)
                        .createFileFromText("text.blood", BloodFileType, next)
                element.firstChild.replace(replacement.firstChild.firstChild)
                return element
            }
        }
    }
}

internal class ManifestGlob(
    element: ManifestString,
    pattern: String,
    private val members: Boolean,
) :
    PsiPolyVariantReferenceBase<ManifestString>(
        element,
        TextRange(1, element.textLength - 1),
        true,
    ) {
    private val segments = pattern.split('/')

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        if (segments.size > 64 || segments.any { it in listOf("", ".", "..") }) return emptyArray()
        val directory = element.containingFile.virtualFile?.parent ?: return emptyArray()
        val matches = linkedSetOf<PsiElement>()
        val visited = hashSetOf<Pair<VirtualFile, Int>>()
        fun visit(node: VirtualFile, index: Int) {
            com.intellij.openapi.progress.ProgressManager.checkCanceled()
            if (!visited.add(node to index) || node.`is`(VFileProperty.SYMLINK)) return
            if (index == segments.size) {
                if (members && node.findChild("package.blood") == null) return
                val target =
                    if (node.isDirectory) element.manager.findDirectory(node)
                    else element.manager.findFile(node)
                if (target != null) matches.add(target)
                return
            }
            if (!node.isDirectory) return
            val segment = segments[index]
            if (segment == "**") visit(node, index + 1)
            val matcher = Regex(segment.split('*').joinToString(".*") { Regex.escape(it) })
            for (child in node.children) {
                if (child.name in setOf(".git", ".idea", ".gradle")) continue
                if (matcher.matches(child.name))
                    visit(child, if (segment == "**") index else index + 1)
            }
        }
        visit(directory, 0)
        return matches.map { PsiElementResolveResult(it) }.toTypedArray()
    }

    override fun handleElementRename(newElementName: String) = element
}

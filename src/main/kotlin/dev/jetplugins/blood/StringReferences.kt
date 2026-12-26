package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VFileProperty
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.*

/** Blood interpolation. An escaped dollar pair and raw / byte strings are literal text. */
internal fun ManifestString.interpolations(): List<PsiReference> {
    val source = text
    if (!source.startsWith('"') || '$' !in source) return emptyList()
    val result = mutableListOf<PsiReference>()
    var at = 0
    while (at < source.length) {
        if (source[at++] != '$') continue
        if (source.getOrNull(at) == '$') {
            at++
            continue
        }
        val braces = source.getOrNull(at) == '{'
        if (braces) at++
        val limit =
            if (braces) source.indexOf('}', at).takeIf { it >= at } ?: break else source.length
        while (at < limit) {
            val c = source[at]
            if (!c.isLetter() && c != '_') {
                if (!braces) break
                at++
                continue
            }
            val start = at++
            while (at < limit && (source[at].isLetterOrDigit() || source[at] == '_')) at++
            val name = source.substring(start, at)
            if (source[start - 1] != '.' && valid(name)) {
                result +=
                    object : PsiReferenceBase<ManifestString>(this, TextRange(start, at), true) {
                        override fun resolve(): PsiElement? {
                            val visible = ScopeResolver.visible(element).filter { it.name == name }
                            return visible.firstOrNull { it.isLocal }
                                ?: visible.singleOrNull {
                                    it.containingFile.ns(it.textOffset) ==
                                        element.containingFile.ns(element.textOffset)
                                }
                        }

                        override fun handleElementRename(newElementName: String): PsiElement {
                            require(valid(newElementName))
                            val next =
                                element.text.replaceRange(
                                    rangeInElement.startOffset,
                                    rangeInElement.endOffset,
                                    newElementName,
                                )
                            val replacement =
                                PsiFileFactory.getInstance(element.project)
                                    .createFileFromText("text.blood", BloodFileType, next)
                            element.firstChild.replace(replacement.firstChild.firstChild)
                            return element
                        }
                    }
            }
            if (!braces) break
        }
    }
    return result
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

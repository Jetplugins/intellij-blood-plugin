// Copyright 2026 Eugene Petrenko. Apache-2.0. Adapted for Blood Pro PSI and IntelliJ 252.
package dev.jetplugins.blood

import com.intellij.codeInsight.codeVision.CodeVisionRelativeOrdering
import com.intellij.codeInsight.hints.codeVision.ReferencesCodeVisionProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.search.PsiSearchHelper.SearchCostResult
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.util.Processor
import java.util.concurrent.atomic.AtomicInteger

/** Shows `3 usages` above a declaration. */
class UsageCounts : ReferencesCodeVisionProvider() {
    override val id: String
        get() = "dev.jetplugins.blood.usages"

    override val relativeOrderings: List<CodeVisionRelativeOrdering>
        get() = emptyList()

    override fun acceptsFile(file: PsiFile): Boolean = file is BloodFile

    override fun acceptsElement(element: PsiElement): Boolean =
        element is NameNode && element.kind in COUNTED

    /** Nothing instead of "no usages": the plugin can't follow every name, so there may be some. */
    override fun getHint(element: PsiElement, file: PsiFile): String? {
        val name = (element as? NameNode)?.name ?: return null
        val scope = GlobalSearchScope.projectScope(element.project)
        // Finding out what each `new` means takes minutes in a large project
        if (
            PsiSearchHelper.getInstance(element.project).isCheapEnoughToSearch(name, scope, null) ==
                SearchCostResult.TOO_MANY_OCCURRENCES
        )
            return null

        val count = AtomicInteger()
        ReferencesSearch.search(element, scope)
            .forEach(Processor { count.incrementAndGet() <= MAX_COUNT })
        return when (val found = count.get()) {
            0 -> null
            1 -> "1 usage"
            in 2..MAX_COUNT -> "$found usages"
            else -> "$MAX_COUNT+ usages"
        }
    }

    private companion object {
        const val MAX_COUNT = 100
        val COUNTED = typeKinds + setOf("fn", "const")
    }
}

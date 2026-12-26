package dev.jetplugins.blood

import com.intellij.execution.Location
import com.intellij.execution.PsiLocation
import com.intellij.execution.testframework.sm.runner.SMTestLocator
import com.intellij.openapi.project.*
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.indexing.FileBasedIndex
import dev.jetplugins.blood.generated.BloodTypes as T
import java.net.URLEncoder

internal fun PsiElement.bloodTestName(): String? {
    if (node?.elementType != T.TEST_CASE) return null
    val name = firstChild?.nextCode()?.text?.removeSurrounding("\"") ?: return null
    val ns = containingFile.ns(textOffset)
    return if (ns.isBlank()) name else "$ns.$name"
}

internal fun testUrl(name: String) = "blood-test://" + URLEncoder.encode(name, Charsets.UTF_8)

internal object BloodTestLocator : SMTestLocator {
    override fun getLocation(
        protocol: String,
        path: String,
        project: Project,
        scope: GlobalSearchScope,
    ): List<Location<*>> {
        if (protocol != "blood-test" || DumbService.isDumb(project)) return emptyList()
        val key = "$protocol://$path"
        val manager = PsiManager.getInstance(project)
        return FileBasedIndex.getInstance()
            .getContainingFiles(DeclarationIndex.id, key, scope)
            .flatMap { file ->
                manager
                    .findFile(file)
                    ?.children
                    .orEmpty()
                    .filter { it.bloodTestName()?.let(::testUrl) == key }
                    .map { PsiLocation(it) }
            }
    }
}

package dev.jetplugins.blood

import com.intellij.lang.Language
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.*
import dev.jetplugins.blood.engine.BloodLanguage
import dev.jetplugins.blood.engine.psi.BloodFile as ExpressionFile

/** The navigation model and full expression grammar share the same document and offsets. */
class BloodViews : FileViewProviderFactory {
    override fun createFileViewProvider(
        file: VirtualFile,
        language: Language?,
        manager: PsiManager,
        eventSystemEnabled: Boolean,
    ): FileViewProvider = Provider(manager, file, eventSystemEnabled)

    private class Provider(manager: PsiManager, file: VirtualFile, events: Boolean) :
        MultiplePsiFilesPerDocumentFileViewProvider(manager, file, events) {
        override fun getBaseLanguage() = Blood

        override fun createFile(lang: Language): PsiFile? =
            if (lang === BloodLanguage) ExpressionFile(this) else super.createFile(lang)

        override fun getLanguages(): Set<Language> = setOf(Blood, BloodLanguage)

        override fun cloneInner(file: VirtualFile) = Provider(manager, file, false)

        override fun findElementAt(offset: Int) = findElementAt(offset, Blood)

        override fun findReferenceAt(offset: Int) = findReferenceAt(offset, Blood)
    }
}

internal fun PsiFile.expressions() = viewProvider.getPsi(BloodLanguage) as? ExpressionFile

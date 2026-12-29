package dev.jetplugins.blood

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.ElementColorProvider
import com.intellij.psi.*
import java.awt.Color
import java.util.Locale

internal fun uiChannels(text: String): List<MatchResult>? {
    val shape = Regex("""^ui\.Color\s*\{([^{}]+)}""").find(text) ?: return null
    val values = Regex("""\b([rgba])\s*:\s*(\d+\.\d+)(?=\s*[,}])""").findAll(shape.value).toList()
    if (values.map { it.groupValues[1] }.toSet() != setOf("r", "g", "b", "a") || values.size != 4)
        return null
    return values
        .sortedBy { "rgba".indexOf(it.groupValues[1]) }
        .takeIf { v -> v.all { it.groupValues[2].toFloat() in 0f..1f } }
}

class UiColors : ElementColorProvider {
    private fun channels(element: PsiElement): List<MatchResult>? {
        if (
            element.firstChild != null ||
                element.textLength != 2 ||
                element.text != "ui" ||
                element.containingFile !is BloodFile
        )
            return null
        val body = element.containingFile.viewProvider.contents
        val offset = element.textOffset
        return uiChannels(body.subSequence(offset, minOf(body.length, offset + 200)).toString())
    }

    override fun getColorFrom(element: PsiElement): Color? {
        val values = channels(element)?.map { it.groupValues[2].toFloat() } ?: return null
        return Color(values[0], values[1], values[2], values[3])
    }

    override fun setColorTo(element: PsiElement, color: Color) {
        val values = channels(element) ?: return
        val file = element.containingFile
        val doc = PsiDocumentManager.getInstance(element.project).getDocument(file) ?: return
        val offset = element.textOffset
        val components = color.getRGBComponents(null)
        WriteCommandAction.runWriteCommandAction(
            element.project,
            "Change Blood UI color",
            null,
            Runnable {
                values
                    .mapIndexed { i, v ->
                        v.groups[2]!!.range to String.format(Locale.ROOT, "%.6f", components[i])
                    }
                    .sortedByDescending { it.first.first }
                    .forEach { (range, value) ->
                        doc.replaceString(offset + range.first, offset + range.last + 1, value)
                    }
            },
            file,
        )
    }
}

// Enter behavior adapted from bloodlines BloodEnterHandler, Apache-2.0.
// Copyright 2026 Stanislav Yurin, AI Security Engineering LLC d/b/a Skanavi.
// Rewritten for Blood Pro's token stream and IntelliJ Platform 252.
package dev.jetplugins.blood

import com.intellij.application.options.CodeStyle
import com.intellij.codeInsight.editorActions.QuoteHandler
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate.Result
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegateAdapter
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.*
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.editor.highlighter.HighlighterIterator
import com.intellij.openapi.util.Ref
import com.intellij.psi.*
import dev.jetplugins.blood.generated.BloodTypes as T

class BloodQuotes : QuoteHandler {
    override fun isInsideLiteral(iterator: HighlighterIterator) = iterator.tokenType == T.STRING

    override fun isOpeningQuote(iterator: HighlighterIterator, offset: Int): Boolean {
        if (iterator.tokenType != T.STRING && iterator.tokenType != TokenType.BAD_CHARACTER)
            return false
        val chars = iterator.document.charsSequence
        return chars.getOrNull(offset) in listOf('"', '\'') &&
            (offset == iterator.start ||
                offset == iterator.start + 1 && chars[iterator.start] in "bcr")
    }

    override fun isClosingQuote(iterator: HighlighterIterator, offset: Int) =
        isInsideLiteral(iterator) &&
            offset == iterator.end - 1 &&
            iterator.document.charsSequence[offset] in "\"'"

    override fun hasNonClosedLiteral(
        editor: Editor,
        iterator: HighlighterIterator,
        offset: Int,
    ): Boolean {
        val next = editor.document.charsSequence.getOrNull(offset + 1) ?: return true
        return next.isWhitespace() || next in ")]},;:."
    }
}

class BloodEnter : EnterHandlerDelegateAdapter() {
    override fun preprocessEnter(
        file: PsiFile,
        editor: Editor,
        caretOffset: Ref<Int>,
        caretAdvance: Ref<Int>,
        dataContext: DataContext,
        originalHandler: EditorActionHandler?,
    ): Result {
        if (file !is BloodFile || editor.selectionModel.hasSelection()) return Result.Continue
        val doc = editor.document
        val caret = caretOffset.get()
        val line = doc.getLineNumber(caret)
        val start = doc.getLineStartOffset(line)
        val left = doc.charsSequence.subSequence(start, caret).toString()
        val right = doc.charsSequence.subSequence(caret, doc.getLineEndOffset(line)).toString()
        val indent = left.takeWhile { it == ' ' || it == '\t' }
        val token = editor.highlighter.createIterator((caret - 1).coerceAtLeast(0))
        if (token.atEnd()) return Result.Continue
        val before = left.trimEnd()
        val text =
            when {
                token.tokenType == Types.comment &&
                    left.trimStart().startsWith("///") &&
                    !left.trimStart().startsWith("////") -> "\n$indent/// "
                token.tokenType == Types.comment &&
                    left.trimStart().startsWith("//") &&
                    right.isNotBlank() -> "\n$indent// "
                token.tokenType in setOf(T.LB, T.LP, T.LS) -> {
                    val style = CodeStyle.getIndentOptions(file)
                    "\n" +
                        indent +
                        if (style.USE_TAB_CHARACTER) "\t" else " ".repeat(style.INDENT_SIZE)
                }
                else -> return Result.Continue
            }
        val closing =
            when (before.lastOrNull()) {
                '{' -> '}'
                '(' -> ')'
                '[' -> ']'
                else -> null
            }
        val suffix =
            if (
                token.tokenType != Types.comment &&
                    closing != null &&
                    right.trimStart().firstOrNull() == closing
            )
                "\n$indent"
            else ""
        doc.replaceString(
            caret,
            caret + right.takeWhile { it.isWhitespace() }.length,
            text + suffix,
        )
        editor.caretModel.moveToOffset(caret + text.length)
        editor.scrollingModel.scrollToCaret(ScrollType.RELATIVE)
        return Result.Stop
    }
}

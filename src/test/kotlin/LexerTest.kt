package dev.jetplugins.blood

import com.intellij.psi.TokenType
import dev.jetplugins.blood.generated.BloodTypes as T
import junit.framework.TestCase

class LexerTest : TestCase() {
    private fun tokens(text: String) = buildList {
        val lexer = BloodLexer()
        lexer.start(text)
        while (lexer.tokenType != null) {
            assertTrue(lexer.tokenEnd > lexer.tokenStart)
            if (lexer.tokenType != TokenType.WHITE_SPACE) add(lexer.tokenType)
            lexer.advance()
        }
    }

    fun testRanges() {
        assertEquals(listOf(T.NUMBER, T.OPERATOR, T.NUMBER), tokens("1..=42"))
    }

    fun testStrings() {
        assertEquals(listOf(T.STRING, T.STRING), tokens("\"a\\\"b\" r##\"raw\"##"))
    }

    fun testError() {
        assertEquals(listOf(TokenType.BAD_CHARACTER), tokens("\"bad"))
    }

    fun testDocs() {
        assertEquals(listOf(Types.comment, T.FN, T.ID), tokens("/// greet\nfn hello"))
    }

    fun testPunctuation() {
        assertEquals(listOf(T.AT, T.ID, T.LP, T.ID, T.RP), tokens("@derive(Copy)"))
    }

    fun testNoStall() {
        tokens((0..65535).map { it.toChar() }.joinToString(""))
    }
}

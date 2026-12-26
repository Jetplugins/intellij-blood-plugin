package dev.jetplugins.blood

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.*
import com.intellij.lexer.LexerBase
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.*
import com.intellij.psi.tree.*
import dev.jetplugins.blood.generated.BloodGeneratedParser
import dev.jetplugins.blood.generated.BloodTypes as T

object Blood : Language("Blood")

object BloodFileType : LanguageFileType(Blood) {
    override fun getName() = "Blood"

    override fun getDescription() = "Blood source"

    override fun getDefaultExtension() = "blood"

    override fun getIcon() = IconLoader.getIcon("/blood.svg", javaClass)
}

object Types {
    @JvmStatic fun element(name: String) = IElementType(name, Blood)

    @JvmStatic fun token(name: String) = IElementType(name, Blood)

    val comment = token("COMMENT")
    val file = IFileElementType(Blood)
}

val keywords =
    "namespace pub priv fn struct enum type trait impl const let test for in if else match is where while loop break return continue move mut view linear needs fails fail catch requires ensures provide from true false assert as extern unsafe service layer"
        .split(" ")
val primitives =
    "u8 u16 u32 u64 i8 i16 i32 i64 f32 f64 bool str Vec Box Option Result Map".split(" ")
private val tokens by lazy {
    mapOf(
        "fn" to T.FN,
        "impl" to T.IMPL,
        "<" to T.LT,
        ">" to T.GT,
        "struct" to T.STRUCT,
        "enum" to T.ENUM,
        "trait" to T.TRAIT,
        "service" to T.SERVICE,
        "layer" to T.LAYER,
        "const" to T.CONST,
        "type" to T.TYPE,
        "let" to T.LET,
        "for" to T.FOR,
        "test" to T.TEST,
        "prop" to T.PROP,
        "namespace" to T.NAMESPACE,
        "(" to T.LP,
        ")" to T.RP,
        "{" to T.LB,
        "}" to T.RB,
        "[" to T.LS,
        "]" to T.RS,
        "." to T.DOT,
        "," to T.COMMA,
        ":" to T.COLON,
        "@" to T.AT,
    )
}

class BloodLexer : LexerBase() {
    private var source: CharSequence = ""
    private var start = 0
    private var end = 0
    private var limit = 0
    private var kind: IElementType? = null

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        source = buffer
        limit = endOffset
        end = startOffset
        advance()
    }

    override fun getTokenStart() = start

    override fun getTokenEnd() = end

    override fun getTokenType() = kind

    override fun getBufferSequence() = source

    override fun getBufferEnd() = limit

    override fun getState() = 0

    private fun at(i: Int = 0) = if (end + i < limit) source[end + i] else '\u0000'

    private fun consume(test: (Char) -> Boolean) {
        while (end < limit && test(at())) end++
    }

    override fun advance() {
        start = end
        kind = if (end >= limit) null else read()
    }

    private fun read(): IElementType {
        val c = source[end++]
        if (c.isWhitespace()) {
            consume(Char::isWhitespace)
            return TokenType.WHITE_SPACE
        }
        if (c == '/' && at() == '/') {
            consume { it != '\n' && it != '\r' }
            return Types.comment
        }
        if (c == '"') {
            val scan = StringScan(source, limit)
            val complete = scan.quoted(start)
            end = scan.end
            return if (complete) T.STRING else TokenType.BAD_CHARACTER
        }
        if ((c == 'b' || c == 'c') && at() == '"') {
            end++
            while (end < limit) {
                when (source[end++]) {
                    '"' -> return T.STRING
                    '\\' -> if (end < limit) end++
                }
            }
            return TokenType.BAD_CHARACTER
        }
        if (c == 'r' && at() == '#' && (at(1).isLetter() || at(1) == '_')) {
            end++
            consume { it.isLetterOrDigit() || it == '_' }
            return T.ID
        }
        if (c == 'r' && at() in listOf('#', '"')) {
            consume { it == '#' }
            val hashes = end - start - 1
            if (at() == '"') {
                end++
                while (end < limit) {
                    if (source[end++] == '"' && (0 until hashes).all { at(it) == '#' }) {
                        end += hashes
                        return T.STRING
                    }
                }
                return TokenType.BAD_CHARACTER
            }
            end = start + 1
        }
        if (c == '"' || c == '\'') {
            while (end < limit) {
                when (source[end++]) {
                    c -> return T.STRING
                    '\\' -> if (end < limit) end++
                    '\n' -> break
                }
            }
            return TokenType.BAD_CHARACTER
        }
        if (c.isLetter() || c == '_') {
            consume { it.isLetterOrDigit() || it == '_' }
            val word = source.subSequence(start, end).toString()
            if (word == "test" && source.getOrNull(start - 1) == '.') return T.ID
            if (word in contextual) {
                var next = end
                while (next < limit && source[next] in " \t") next++
                val after = source.getOrNull(next)
                if (word == "prop" && after == '"') return T.PROP
                if (
                    word in declWords &&
                        source.getOrNull(start - 1) != '.' &&
                        !(source.subSequence(next, minOf(next + 3, limit)).toString().let {
                            it == "in " || it == "in\t"
                        }) &&
                        (after?.isLetter() == true ||
                            after == '_' ||
                            (word == "impl" && after == '<'))
                )
                    return tokens.getValue(word)
                return T.ID
            }
            return tokens[word] ?: if (word in keywords) T.KEYWORD else T.ID
        }
        if (c.isDigit()) {
            consume { it.isLetterOrDigit() || it == '_' }
            if (at() == '.' && at(1).isDigit()) {
                end++
                consume { it.isLetterOrDigit() || it == '_' }
            }
            return T.NUMBER
        }
        if (c == '=' && at() == '>') {
            end++
            return T.FAT_ARROW
        }
        if ("$c${at()}" in pairs) {
            end++
            if (c == '.' && at() == '=') end++
            return T.OPERATOR
        }
        if (c == '$') return T.SPLICE
        return tokens[c.toString()]
            ?: if (c in "+-*/%=!&|<>^~?;#") T.OPERATOR else TokenType.BAD_CHARACTER
    }

    companion object {
        private val contextual =
            dev.jetplugins.blood.engine.BloodTypes.CONTEXTUAL_WORDS +
                setOf("view", "fail", "provide", "unsafe", "assert")
        private val declWords = setOf("type", "impl", "trait", "service", "layer")
        private val pairs =
            setOf(
                "..",
                "==",
                "!=",
                "<=",
                ">=",
                "->",
                "=>",
                "??",
                "&&",
                "||",
                "+=",
                "-=",
                "*=",
                "/=",
            )
    }
}

class BloodFile(view: FileViewProvider) : PsiFileBase(view, Blood) {
    override fun getFileType() = BloodFileType
}

class BloodParser : ParserDefinition {
    override fun createLexer(project: Project) = BloodLexer()

    override fun createParser(project: Project) = BloodGeneratedParser()

    override fun getFileNodeType() = Types.file

    override fun getCommentTokens() = TokenSet.create(Types.comment)

    override fun getStringLiteralElements() = TokenSet.create(T.STRING)

    override fun createElement(node: ASTNode) = T.Factory.createElement(node)

    override fun createFile(viewProvider: FileViewProvider) = BloodFile(viewProvider)
}

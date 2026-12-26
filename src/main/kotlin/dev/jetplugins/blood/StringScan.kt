package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange

/** Shared bounded scanner so embedded quotes never terminate an outer format literal. */
internal class StringScan(val s: CharSequence, val limit: Int = s.length) {
    val identifiers = mutableListOf<TextRange>()
    val invalid = mutableListOf<TextRange>()
    var end = 0

    private fun at(offset: Int = 0) = if (end + offset < limit) s[end + offset] else '\u0000'

    private fun identifier() {
        val start = end++
        while (at().isLetterOrDigit() || at() == '_') end++
        val word = s.subSequence(start, end).toString()
        if (s.getOrNull(start - 1) != '.' && valid(word)) identifiers += TextRange(start, end)
    }

    fun quoted(start: Int, depth: Int = 0): Boolean {
        end = start + 1
        if (depth > 64) return false
        val quote = s[start]
        val block = quote == '"' && at() == quote && at(1) == quote
        if (block) end += 2
        while (end < limit) {
            when {
                at() == quote && (!block || (at(1) == quote && at(2) == quote)) -> {
                    end += if (block) 3 else 1
                    return true
                }
                at() == '\n' && !block -> {
                    end++
                    return false
                }
                at() == '\\' -> {
                    val from = end++
                    if (end >= limit) return false
                    if (at() !in """nrt0\'"xu""") invalid += TextRange(from, end + 1)
                    end++
                }
                quote == '"' && at() == '$' -> {
                    end++
                    when {
                        at() == '$' -> end++
                        at() == '{' -> if (!expression(depth + 1)) return false
                        at().isLetter() || at() == '_' -> identifier()
                    }
                }
                else -> end++
            }
        }
        return false
    }

    private fun expression(depth: Int): Boolean {
        var braces = 1
        end++
        while (end < limit) {
            when {
                at() == '"' || at() == '\'' -> if (!quoted(end, depth)) return false
                at() == '{' -> {
                    braces++
                    end++
                }
                at() == '}' -> {
                    braces--
                    end++
                    if (braces == 0) return true
                }
                at() == '/' && at(1) == '/' -> while (end < limit && at() != '\n') end++
                at().isLetter() || at() == '_' -> identifier()
                else -> end++
            }
        }
        return false
    }
}

package dev.jetplugins.blood

import com.google.gson.JsonParser
import com.intellij.diff.*
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.execution.filters.*
import com.intellij.openapi.project.Project
import java.io.File

internal data class Draws(val seed: ULong, val values: List<ULong>) {
    fun display() = buildString {
        appendLine("Seed    $seed")
        values.forEachIndexed { i, v -> appendLine("Draw " + (i + 1) + "    $v") }
    }
}

internal fun decodeTape(test: String, token: String): Draws {
    val prefix = "bt1_" + test.toByteArray().size + "_" + test + "_"
    require(token.startsWith(prefix)) { "The replay token does not match this test." }
    val nums =
        token.removePrefix(prefix).split('_').map {
            requireNotNull(it.toULongOrNull()) { "Invalid replay data." }
        }
    return Draws(nums.first(), nums.drop(1))
}

internal fun regression(source: String, start: Int, r: Repro): Pair<Int, String> {
    val draws = decodeTape(r.test, r.reduced)
    val header =
        requireNotNull(
            Regex(
                    """test\s+"([^"\\]+)"\s*\(\s*(\w+):\s*u64,\s*mut\s+(\w+):\s*std\.Tape\s*\)\s*\{"""
                )
                .matchAt(source, start)
        ) {
            "Choose a property with a u64 seed and a mutable std.Tape."
        }
    val (title, seed, tape) = header.destructured
    val name = "$title · regression"
    require("\"$name\"" !in source) { "This regression already exists." }
    val begin = header.range.last + 1
    var depth = 1
    val code = uiCode(source)
    val end =
        (begin until code.length).firstOrNull {
            when (code[it]) {
                '{' -> depth++
                '}' -> depth--
            }
            depth == 0
        } ?: error("Finish the test body first.")
    val body = source.substring(begin, end).trimIndent().prependIndent("    ")
    val values = draws.values.joinToString(", ") { it.toString() + "u64" }
    return end + 1 to
        ("""

test "$name" {
    let $seed = """ +
            draws.seed +
            """u64
    let $tape = std.Tape.replaying_strict([$values])
$body
    assert std.tape.check_exact($tape) is .None
}""")
}

internal fun BloodContext.compareDraws(r: Repro) {
    val factory = DiffContentFactory.getInstance()
    fun content(token: String) = factory.create(decodeTape(r.test, token).display())
    val steps = listOf(r.original) + r.steps + r.reduced
    fun diff(i: Int, j: Int) {
        DiffManager.getInstance()
            .showDiff(
                project,
                SimpleDiffRequest(
                    r.test,
                    content(steps[i]),
                    content(steps[j]),
                    if (i == 0) "Original" else "Step $i",
                    if (j == steps.lastIndex) "Reduced" else "Step $j",
                ),
            )
    }
    if (steps.size == 2) diff(0, 1)
    else {
        val options = listOf("Original and reduced") + (1..steps.lastIndex).map { "Change $it" }
        choose("Shrink history", options) {
            val i = options.indexOf(it)
            if (i == 0) diff(0, steps.lastIndex) else diff(i - 1, i)
        }
    }
}

internal const val DEBUG_CASE = "Debug reduced case in VM  ·  "

internal fun replayFilter(project: Project) = Filter { line, end ->
    val start = line.indexOf(DEBUG_CASE)
    if (start < 0) return@Filter null
    val token = line.substring(start + DEBUG_CASE.length).trimEnd()
    val r =
        project.getUserData(recorded)?.singleOrNull { it.reduced == token } ?: return@Filter null
    Filter.Result(
        end - line.length + start,
        end - line.length + start + DEBUG_CASE.trimEnd().length,
        HyperlinkInfo {
            val ctx = BloodContext(project, null, null)
            ctx.safe {
                ctx.cli(
                    listOf("--json", "test", "--engine", "vm", "--trace", "--replay", token),
                    File(r.cwd),
                    acceptFailure = true,
                ) { raw ->
                    val result = JsonParser.parseString(raw).asJsonObject
                    ctx.show("Reduced case.txt", formatTrace(result).ifBlank { raw })
                    ctx.showTrace(result, r.test)
                }
            }
        },
    )
}

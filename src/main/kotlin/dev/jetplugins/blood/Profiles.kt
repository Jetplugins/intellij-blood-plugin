package dev.jetplugins.blood

import com.intellij.diff.*
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.util.Key

internal fun profileEntry(manifest: String): String {
    val masked = uiCode(manifest)
    val match =
        Regex("""\bentry\s*:\s*"([\w.]+)"""").findAll(manifest).firstOrNull {
            masked[it.range.first] == 'e'
        }
    return match?.groupValues?.get(1).orEmpty()
}

private fun BloodContext.executable(): String? {
    val file = root.resolve("package.blood")
    val entry = if (file.isFile && file.length() <= 1048576) profileEntry(file.readText()) else ""
    val value = ask("Executable entry point", entry) ?: return null
    require(value.matches(Regex("""[A-Za-z_]\w*(?:\.\w+)*"""))) {
        "Use a qualified entry such as app.main."
    }
    return value
}

internal fun profileArgs(entry: String, flag: String, symbol: String? = null) =
    listOf("profile", entry) +
        (if (flag == "--lines") listOf("--sample") else emptyList()) +
        flag +
        (if (symbol == null) emptyList() else listOf("--fn", symbol, "--limit", "10"))

internal fun BloodContext.profile() {
    val modes =
        linkedMapOf(
            "CPU samples" to "--sample",
            "Source lines" to "--lines",
            "Allocations" to "--alloc",
            "Live heap" to "--heap-live",
            "Bounds and trap checks" to "--prove",
            "Static analysis" to "--static",
        )
    choose("Profile Active Package", modes.keys.toList()) { mode ->
        cli(
            profileArgs(executable() ?: return@choose, modes.getValue(mode)),
            acceptFailure = true,
        ) {
            show("$mode.txt", it)
        }
    }
}

private val asmHistory = Key.create<Pair<String, String>>("blood.asm")

internal fun BloodContext.assembly() {
    val symbol = ask("Function name", word)?.takeIf { it.matches(Regex("""[\w.]+""")) } ?: return
    val source = text
    val entry = executable() ?: return
    cli(profileArgs(entry, "--asm", symbol)) { output ->
        val key = root.path + "#" + entry + "#" + symbol
        val old = project.getUserData(asmHistory)?.takeIf { it.first == key }?.second
        project.putUserData(asmHistory, key to output)
        val modes =
            listOfNotNull(
                "SIMD and bounds",
                "Compare with source",
                if (old != null) "Compare with previous assembly" else null,
            )
        choose("Assembly · $symbol", modes) { mode ->
            if (mode == modes.first()) {
                vectorView(output)
                return@choose
            }
            val compare = old != null && mode == modes.last()
            val c = DiffContentFactory.getInstance()
            DiffManager.getInstance()
                .showDiff(
                    project,
                    SimpleDiffRequest(
                        symbol,
                        if (compare) c.create(requireNotNull(old))
                        else c.create(project, source, BloodFileType),
                        c.create(output),
                        if (compare) "Previous" else "Source",
                        "Assembly",
                    ),
                )
        }
    }
}

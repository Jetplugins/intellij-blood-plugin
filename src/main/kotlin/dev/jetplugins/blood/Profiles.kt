package dev.jetplugins.blood

import com.intellij.diff.*
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.util.Key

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
            listOf("profile") +
                (if (mode == "Source lines") listOf("--sample") else emptyList()) +
                modes.getValue(mode),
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
    cli(listOf("profile", "--fn", symbol, "--asm")) { output ->
        val key = root.path + "#" + symbol
        val old = project.getUserData(asmHistory)?.takeIf { it.first == key }?.second
        project.putUserData(asmHistory, key to output)
        val compare =
            old != null &&
                confirm(
                    "Compare against previous assembly? Cancel to see the source instead.",
                    "Compare",
                )
        val c = DiffContentFactory.getInstance()
        DiffManager.getInstance()
            .showDiff(
                project,
                SimpleDiffRequest(
                    symbol,
                    if (compare) c.create(old) else c.create(project, source, BloodFileType),
                    c.create(output),
                    if (compare) "Previous" else "Source",
                    "Assembly",
                ),
            )
    }
}

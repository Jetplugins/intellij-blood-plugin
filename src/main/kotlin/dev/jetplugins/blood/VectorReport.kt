package dev.jetplugins.blood

import java.io.File

private val marker = Regex("""^;\s+(.+?\.blood):(\d+)(?::(\d+))?\s*$""")
private val packed =
    Regex(
        """(?i)\b(?:[yz]mm\d+|v\d+\.\d+[bhsd]|z\d+\.[bhsd]|v?(?:add|sub|mul|div|max|min|sqrt|fmadd\d*|cmp\w*)(?:ps|pd)|v?p(?:add|sub|mul|xor|and|or|shuf)\w*)\b"""
    )
private val checkName =
    Regex(
        """(?i)(?:bounds?[_.$-]?(?:check|fail|error)|out[_.$-]of[_.$-]bounds|index[_.$-]out[_.$-]of[_.$-]range)"""
    )
private val trap = Regex("""(?i)\b(?:ud2|brk|trap|unreachable)\b""")
private val address = Regex("""^\s*[a-fA-F0-9]+:\s+""")

internal fun vectorReport(raw: String, root: File): List<InsightRow> = buildList {
    var location: BloodLocation? = null
    var symbol = ""
    val files = mutableMapOf<String, Boolean>()
    val base = root.absoluteFile.normalize()
    for (line in raw.lineSequence()) {
        if (line.startsWith("ASM ")) {
            location = null
            symbol = line.removePrefix("ASM ").substringBefore(" (")
            continue
        }
        val m = marker.matchEntire(line)
        if (m != null) {
            val (file, row, col) = m.destructured
            val local =
                files.getOrPut(file) {
                    val path = base.resolve(file).normalize()
                    path.startsWith(base) && path.isFile
                }
            location =
                if (local)
                    BloodLocation(file, row.toIntOrNull() ?: 1, col.toIntOrNull() ?: 1, symbol)
                else null
            continue
        }
        if (!address.containsMatchIn(line)) continue
        val instruction = line.replaceFirst(address, "").trim()
        val kind =
            when {
                checkName.containsMatchIn(instruction) -> "Bounds symbol"
                packed.containsMatchIn(instruction.substringBefore('<')) -> "SIMD"
                trap.containsMatchIn(instruction) -> "Trap"
                else -> continue
            }
        val place = location?.let { File(it.path).name + ":" + it.line } ?: "No local mapping"
        add(
            InsightRow(
                kind,
                location?.line?.toString() ?: "—",
                instruction,
                "$symbol  ·  $place\n" + line.trim(),
                location,
            )
        )
        if (size == 2000) break
    }
}

internal fun BloodContext.vectorView(output: String) {
    val owner = project
    com.intellij.openapi.application.ApplicationManager.getApplication().executeOnPooledThread {
        val rows = vectorReport(output, root)
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
            if (!owner.isDisposed)
                safe {
                    explore(
                        "SIMD and Bounds",
                        if (rows.isEmpty())
                            "No recognized packed instructions, bounds symbols or traps. Use the full assembly to inspect scalar code."
                        else
                            "Recognized instructions and named bounds checks · Up to 2,000 matches\nTraps may have other causes. Use Profile Package → Bounds and trap checks for compiler evidence.",
                        rows,
                        listOf("Kind", "Line", "Instruction"),
                    )
                }
        }
    }
}

package dev.jetplugins.blood

import com.google.gson.*
import java.util.Locale

internal fun benchRows(current: JsonObject, old: JsonObject?): List<Array<String>> {
    val previous =
        old?.takeIf { it.field("target") == current.field("target") }
            ?.rows("rows")
            ?.associateBy { it.field("name") }
    fun num(n: Double?) = if (n == null) "—" else String.format(Locale.ROOT, "%.2f", n)
    return current.rows("rows").map { row ->
        val name = row.field("name")
        val before = previous?.get(name)?.field("median_ns")?.toDoubleOrNull()
        val median = row.field("median_ns").toDoubleOrNull()
        val delta =
            if (before != null && before > 0 && median != null)
                num((median / before - 1) * 100) + "%"
            else "—"
        arrayOf(
            name,
            num(before),
            num(median),
            delta,
            *listOf("p95_ns", "insts", "allocs", "buffer_copies")
                .map { num(row.field(it).toDoubleOrNull()) }
                .toTypedArray(),
        )
    }
}

internal fun BloodContext.benchmarks() {
    val choices =
        listOf("Run benchmarks", "Save baseline", "Compare with baseline", "Browse saved results")
    choose("Blood Benchmarks", choices) { op ->
        val index = choices.indexOf(op)
        val store = root.resolve(".blood/bench")
        fun run(args: List<String>, old: JsonObject? = null) {
            json("bench", *args.toTypedArray(), failed = true) { r ->
                val current = timingData(r)
                benchmarkTable(
                    current,
                    old,
                    if (old != null)
                        "Compared with " + java.io.File(args.last()).nameWithoutExtension
                    else "Latest run",
                    true,
                )
                if (
                    (r.has("exit_code") && r.field("exit_code") != "0") ||
                        r.get("notes")?.asJsonArray?.size()?.let { it > 0 } == true
                )
                    details("Benchmark diagnostics", r.get("notes").toString())
            }
        }
        when (index) {
            0 -> run(emptyList())
            1 ->
                ask("Baseline name", "before")?.let { tag ->
                    require(tag.matches(Regex("""[a-zA-Z0-9_][-a-zA-Z0-9_]*"""))) {
                        "Use a simple baseline name."
                    }
                    if (
                        !store.resolve("$tag.jsonl").exists() ||
                            confirm("Replace baseline $tag?", "Replace")
                    )
                        run(listOf("--save", tag))
                }
            else ->
                choose(
                    "Saved Benchmarks",
                    store
                        .listFiles()
                        .orEmpty()
                        .filter { it.extension == "jsonl" }
                        .sortedByDescending { it.lastModified() }
                        .map { it.name },
                ) { name ->
                    val file = store.resolve(name)
                    require(
                        file.length() < 8_000_000 &&
                            file.canonicalFile.parentFile == store.canonicalFile
                    )
                    val before =
                        JsonParser.parseString(file.readLines().last { it.isNotBlank() })
                            .asJsonObject
                    if (index == 3) benchmarkTable(before, null, name)
                    else run(listOf("--compare", file.absolutePath), before)
                }
        }
    }
}

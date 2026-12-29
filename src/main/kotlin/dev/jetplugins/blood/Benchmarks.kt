package dev.jetplugins.blood

import com.google.gson.*
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.*
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.util.Locale
import javax.swing.table.DefaultTableModel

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
    fun table(current: JsonObject, old: JsonObject?, label: String) {
        val model =
            object :
                DefaultTableModel(
                    arrayOf(
                        "Benchmark",
                        "Base ns",
                        "Median ns",
                        "Change",
                        "P95 ns",
                        "Instructions",
                        "Allocations",
                        "Copies",
                    ),
                    0,
                ) {
                override fun isCellEditable(row: Int, column: Int) = false
            }
        benchRows(current, old).forEach { model.addRow(it) }
        object : DialogWrapper(project) {
                init {
                    title = "Blood Benchmarks · " + current.field("target") + " · " + label
                    init()
                }

                override fun createActions(): Array<javax.swing.Action> = arrayOf(okAction)

                override fun createCenterPanel() =
                    JBScrollPane(
                            JBTable(model).apply {
                                autoCreateRowSorter = true
                                autoResizeMode = javax.swing.JTable.AUTO_RESIZE_OFF
                                columnModel.getColumn(0).preferredWidth = 240
                                for (i in 1..7) columnModel.getColumn(i).preferredWidth = 96
                                accessibleContext.accessibleName = "Benchmark comparison"
                            }
                        )
                        .apply { preferredSize = JBUI.size(940, 300) }
            }
            .show()
    }
    choose("Blood Benchmarks", choices) { op ->
        val index = choices.indexOf(op)
        val store = root.resolve(".blood/bench")
        fun run(args: List<String>, old: JsonObject? = null) {
            json("bench", *args.toTypedArray(), failed = true) { r ->
                val current =
                    r.get("baseline")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: error(r.toString())
                table(current, old, r.field("status"))
                if (r.field("exit_code") != "0" || r.get("notes")?.toString() != "[]")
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
                    if (index == 3) table(before, null, name)
                    else run(listOf("--compare", file.absolutePath), before)
                }
        }
    }
}

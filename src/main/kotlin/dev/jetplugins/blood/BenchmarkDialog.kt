package dev.jetplugins.blood

import com.google.gson.JsonObject
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.*
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.*
import java.awt.BorderLayout
import javax.swing.*
import javax.swing.table.*

internal fun BloodContext.benchmarkTable(
    current: JsonObject,
    old: JsonObject?,
    label: String,
    remember: Boolean = false,
) {
    val rows = benchRows(current, old)
    if (remember) {
        val byName = rows.take(2000).mapNotNull { r -> timingHint(r)?.let { r[0] to it } }.toMap()
        val comparison = root.path to byName
        if (project.getUserData(lastComparison) != comparison) {
            project.putUserData(lastComparison, comparison)
            restartBenchmarkHints(project)
        }
    }
    if (rows.isEmpty()) {
        details(
            "Blood Benchmarks",
            "No benchmarks found. Define a public bench_ function taking a mutable std.perf.Bencher.",
        )
        return
    }
    val comparing = old != null && current.field("target") == old.field("target")
    val columns = if (comparing) listOf(0, 2, 3, 4) else listOf(0, 2, 4)
    val headers = listOf("Benchmark", "Base ns", "Median ns", "Change", "P95 ns")
    val model =
        object : DefaultTableModel(columns.map { headers[it] }.toTypedArray(), 0) {
            override fun isCellEditable(row: Int, column: Int) = false
        }
    rows.forEach { row ->
        model.addRow(
            columns
                .map {
                    if (it == 3 && (row[it].removeSuffix("%").toDoubleOrNull() ?: 0.0) > 0)
                        "+" + row[it]
                    else row[it]
                }
                .toTypedArray()
        )
    }
    val table = JBTable(model)
    val detail =
        JBTextArea(4, 0).apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            font = UIUtil.getLabelFont()
            accessibleContext.accessibleName = "Selected benchmark metrics"
        }
    val sorter = TableRowSorter(model)
    val right = InsightCell(true)
    for (i in 1 until columns.size) {
        table.columnModel.getColumn(i).apply {
            minWidth = JBUI.scale(80)
            preferredWidth = JBUI.scale(105)
            maxWidth = JBUI.scale(128)
            cellRenderer = right
        }
        sorter.setComparator(
            i,
            compareBy<String> { it.removeSuffix("%").toDoubleOrNull() ?: Double.NEGATIVE_INFINITY },
        )
    }
    table.apply {
        rowSorter = sorter
        accessibleContext.accessibleName = "Benchmark timings"
        rowHeight = JBUI.scale(30)
        setDefaultRenderer(Any::class.java, InsightCell())
        columnModel.getColumn(0).preferredWidth = JBUI.scale(350)
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        selectionModel.addListSelectionListener {
            if (selectedRow >= 0) {
                val r = rows[convertRowIndexToModel(selectedRow)]
                detail.text =
                    r[0] +
                        "\n" +
                        (timingHint(r)?.let { "Baseline " + r[1] + " ns    ·    " + it + "\n" }
                            ?: "") +
                        "Instructions  " +
                        r[5] +
                        "     ·     Allocations  " +
                        r[6] +
                        "     ·     Buffer copies  " +
                        r[7]
                detail.caretPosition = 0
            }
        }
        setRowSelectionInterval(0, 0)
    }
    val info =
        listOf(
                current.field("target"),
                label,
                if (old != null && !comparing) "Target differs. Changes unavailable." else "",
            )
            .filter { it.isNotBlank() }
            .joinToString("   ·   ")
    object : DialogWrapper(project, true) {
            init {
                title = "Blood Benchmarks"
                isResizable = true
                setOKButtonText("Done")
                init()
            }

            override fun createActions() = arrayOf(okAction)

            override fun getPreferredFocusedComponent() = table

            override fun createCenterPanel() =
                JPanel(BorderLayout(0, JBUI.scale(10))).apply {
                    preferredSize = JBUI.size(710, 172 + minOf(8, rows.size) * 30)
                    add(
                        JBLabel(info).apply {
                            toolTipText = info
                            putClientProperty("html.disable", true)
                        },
                        BorderLayout.NORTH,
                    )
                    add(JBScrollPane(table))
                    add(
                        JBScrollPane(detail).apply {
                            border = JBUI.Borders.empty()
                            viewport.isOpaque = false
                            isOpaque = false
                        },
                        BorderLayout.SOUTH,
                    )
                }
        }
        .show()
}

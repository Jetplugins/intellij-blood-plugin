package dev.jetplugins.blood

import com.google.gson.JsonObject
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.*
import javax.swing.*

internal fun reportLocation(raw: String): BloodLocation? {
    val m = Regex("""(?:^|\s)([^\n]+?\.blood):(\d+):(\d+)(?:\b|$)""").find(raw) ?: return null
    val (path, line, col) = m.destructured
    return BloodLocation(
        path,
        line.toIntOrNull() ?: return null,
        col.toIntOrNull() ?: return null,
        raw,
    )
}

internal fun traceRows(report: JsonObject) =
    report.rows("choices").flatMap { test ->
        test
            .get("observation")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?.rows("history")
            .orEmpty()
            .map { e ->
                val kind = e.get("kind")
                val event =
                    if (kind?.isJsonObject == true)
                        kind.asJsonObject.keySet().firstOrNull().orEmpty()
                    else e.field("kind")
                val source = e.get("span")?.takeUnless { it.isJsonNull }
                val loc =
                    if (source?.isJsonObject == true) {
                        val obj = source.asJsonObject
                        reportLocation(
                            (obj.field("file").ifBlank { obj.field("path") }) +
                                ":" +
                                obj.field("line") +
                                ":" +
                                obj.field("column").ifBlank { "1" }
                        )
                    } else reportLocation(e.field("span"))
                val task =
                    e.field("fiber").ifBlank { e.field("task") }.ifBlank { e.field("symbol") }
                val time =
                    e.field("time_ns").takeIf { it.isNotEmpty() }?.let { " · $it ns" }.orEmpty()
                val label =
                    when {
                        event.contains("winner", true) -> "Winner"
                        event.contains("cleanup", true) -> "Cleanup"
                        event.contains("cancel", true) -> "Cancellation"
                        event.contains("spawn", true) || event.contains("fork", true) -> "Spawn"
                        else -> event.ifBlank { "VM" }
                    }
                InsightRow(
                    label,
                    e.field("step"),
                    task,
                    e.field("symbol") +
                        time +
                        "\n" +
                        kind.toString() +
                        if (loc != null) " · " + loc.path + ":" + loc.line else "",
                    loc,
                )
            }
    }

internal class TaskChart(private val events: List<InsightRow>) : JPanel() {
    var current = 0
        set(value) {
            field = value
            repaint()
        }

    init {
        preferredSize = JBUI.size(500, 122)
        getAccessibleContext().accessibleName = "Task events in execution order"
        toolTipText = "Select an event in the table to follow its task"
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val selected = events.getOrNull(current) ?: return
        val from = (current - 75).coerceAtLeast(0)
        val shown = events.subList(from, minOf(from + 151, events.size))
        val lanes = (listOf(selected.description) + shown.map { it.description }).distinct().take(5)
        val left = minOf(width / 3, JBUI.scale(168))
        val step = (width - left - 20).toDouble() / maxOf(1, shown.size - 1)
        val row = height / lanes.size
        val canvas = g.create() as Graphics2D
        try {
            canvas.setRenderingHint(
                RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON,
            )
            canvas.font = UIUtil.getLabelFont()
            for ((i, name) in lanes.withIndex()) {
                val mid = row * i + row / 2
                canvas.color =
                    if (i == 0) UIUtil.getLabelForeground() else UIUtil.getContextHelpForeground()
                val label =
                    SwingUtilities.layoutCompoundLabel(
                        canvas.fontMetrics,
                        name,
                        null,
                        SwingConstants.CENTER,
                        SwingConstants.LEFT,
                        SwingConstants.CENTER,
                        SwingConstants.RIGHT,
                        Rectangle(0, 0, left - 12, row),
                        Rectangle(),
                        Rectangle(),
                        0,
                    )
                canvas.drawString(label, 0, mid + canvas.fontMetrics.ascent / 2)
                canvas.color = JBColor.border()
                canvas.drawLine(left, mid, width - 8, mid)
                for ((j, event) in shown.withIndex()) {
                    if (event.description != name) continue
                    val x = left + (step * j).toInt()
                    canvas.color =
                        when (event.event) {
                            "Cancellation",
                            "Cleanup" -> JBColor(0xba5317, 0xffaa59)
                            "Winner" -> JBColor(0x147546, 0x6ac790)
                            else -> JBColor(0x3574d4, 0x6ca7f8)
                        }
                    canvas.fillOval(x - 3, mid - 3, 7, 7)
                    if (j + from == current) {
                        canvas.stroke = BasicStroke(2f)
                        canvas.drawOval(x - 7, mid - 7, 14, 14)
                    }
                }
            }
        } finally {
            canvas.dispose()
        }
    }
}

internal fun BloodContext.showTrace(report: JsonObject, title: String) {
    val rows = traceRows(report)
    if (rows.isEmpty()) {
        val note = report.rows("choices").joinToString("\n") { it.field("refusal") }.trim()
        details(
            "VM Execution Timeline",
            note.ifBlank {
                "The VM did not return events for this test. Check the test name and engine."
            },
        )
        return
    }
    val chart = TaskChart(rows)
    explore(
        "VM Execution Timeline",
        title.take(100) +
            " · " +
            rows.size +
            " events\nEvent order · Task IDs when reported, otherwise function names.",
        rows,
        listOf("Event", "Step", "Task or function"),
        graphic = chart,
    ) {
        chart.current = it
    }
}

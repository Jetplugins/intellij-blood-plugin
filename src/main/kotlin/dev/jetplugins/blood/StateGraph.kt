package dev.jetplugins.blood

import com.intellij.diff.*
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.util.Key
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import java.awt.*
import javax.swing.*

internal data class Edge(val from: String, val label: String, val to: String)

internal fun transitions(raw: String) =
    proofSteps(raw).mapNotNull { line ->
        val text = line.replaceFirst(Regex("""^\d+\.\s*"""), "")
        if (" --> " !in text) return@mapNotNull null
        val left = text.substringBefore(" --> ")
        val right = text.substringAfter(" --> ")
        Edge(
            left.substringBefore(" -- "),
            left.substringAfter(" -- ", right.substringAfter(" : ", "Start")),
            right.substringBefore(" : "),
        )
    }

// Shortest path through the reported graph only. A partial witness cannot establish reachability
// elsewhere.
internal fun shortest(edges: List<Edge>, goal: String): List<Edge> {
    val start = edges.firstOrNull()?.from ?: return emptyList()
    val links = edges.groupBy { it.from }
    val todo = ArrayDeque(listOf(start))
    val previous = mutableMapOf<String, Edge>()
    while (todo.isNotEmpty()) {
        val state = todo.removeFirst()
        if (state == goal) break
        for (edge in links[state].orEmpty()) {
            if (edge.to != start && previous.putIfAbsent(edge.to, edge) == null)
                todo.addLast(edge.to)
        }
    }
    return generateSequence(previous[goal]) { previous[it.from] }.toList().asReversed()
}

private val history = Key.create<Pair<String, String>>("blood.previous.proof")

internal fun BloodContext.graph(raw: String, key: String) {
    val verdict = proofSummary(raw) ?: "No verdict supplied"
    val prior = project.getUserData(history)?.takeIf { it.first == key }?.second
    project.putUserData(history, key to raw.take(256000))
    val edges = transitions(raw)
    if (edges.isEmpty() && prior == null) {
        details("Verification", verdict + "\n" + raw.take(1600))
        return
    }
    val violated = verdict.startsWith("FAIL") || verdict.startsWith("VIOLATED")
    val path = if (violated && edges.isNotEmpty()) shortest(edges, edges.last().to) else emptyList()
    val loc =
        raw.lineSequence().mapNotNull { reportLocation(it.substringAfter(" at ")) }.firstOrNull()
    val routeEdges = path.toHashSet()
    val rows =
        edges
            .mapIndexed { i, e ->
                InsightRow(
                    e.label,
                    i.toString(),
                    e.to,
                    e.from +
                        "  →  " +
                        e.to +
                        "\n" +
                        if (e in routeEdges) "On the shortest recorded path to the final state."
                        else "Recorded transition.",
                    loc,
                )
            }
            .ifEmpty { listOf(InsightRow("Verdict", "—", verdict, raw.take(4096), loc)) }
    val header = JPanel(BorderLayout())
    val flow = JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(5), JBUI.scale(6)))
    val scroll =
        JBScrollPane(
            flow,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED,
        )
    scroll.preferredSize = JBUI.size(400, 65)
    val play = JButton("Play")
    val compare = JButton("Compare with Previous")
    compare.isEnabled = prior != null
    compare.toolTipText =
        if (prior == null) "Run this verification again to compare reports"
        else "Open a side-by-side diff"
    val route = JComboBox<String>().apply { isEnabled = edges.isNotEmpty() }
    route.accessibleContext.accessibleName = "Outgoing transitions"
    val controls = JPanel(BorderLayout(JBUI.scale(6), 0))
    controls.add(play, BorderLayout.WEST)
    controls.add(route)
    controls.add(compare, BorderLayout.EAST)
    header.add(scroll)
    header.add(controls, BorderLayout.SOUTH)
    lateinit var dialog: EvidenceDialog
    var updating = false
    var outgoing = listOf<IndexedValue<Edge>>()
    fun select(i: Int) {
        val edge = edges.getOrNull(i) ?: return
        updating = true
        flow.removeAll()
        for (j in maxOf(0, i - 3)..minOf(edges.lastIndex, i + 3)) {
            val node = edges[j]
            if (flow.componentCount > 0)
                flow.add(JBLabel(if (node.from == edges[j - 1].to) "→" else "·"))
            val item =
                JToggleButton(
                    (if (j == i) "✓  " else "") +
                        node.to.take(27) +
                        (if (node.to.length > 27) "…" else ""),
                    j == i,
                )
            item.putClientProperty("html.disable", true)
            item.accessibleContext.accessibleName = "Step $j " + node.to
            item.toolTipText = node.to
            item.addActionListener { dialog.change(j) }
            flow.add(item)
            if (j == i)
                SwingUtilities.invokeLater {
                    if (item.isShowing) item.scrollRectToVisible(Rectangle(item.size))
                }
        }
        flow.revalidate()
        flow.repaint()
        outgoing = edges.withIndex().filter { it.value.from == edge.to }
        route.removeAllItems()
        route.addItem(if (outgoing.isEmpty()) "Final state" else "Follow a transition…")
        outgoing.forEach { route.addItem(it.value.label + " → " + it.value.to) }
        route.isEnabled = outgoing.isNotEmpty()
        updating = false
    }
    route.addActionListener {
        if (!updating) outgoing.getOrNull(route.selectedIndex - 1)?.let { dialog.change(it.index) }
    }
    compare.addActionListener {
        if (prior != null) {
            val factory = DiffContentFactory.getInstance()
            DiffManager.getInstance()
                .showDiff(
                    project,
                    SimpleDiffRequest(
                        "Verification results",
                        factory.create(prior),
                        factory.create(raw),
                        "Previous",
                        "Current",
                    ),
                )
        }
    }
    val summary =
        verdict +
            "\n" +
            if (path.isEmpty()) "Recorded transitions only"
            else "Shortest recorded path · " + path.joinToString(" → ") { it.label }
    dialog =
        EvidenceDialog(
            project,
            "Verification Explorer",
            summary,
            rows,
            listOf("Transition", "Step", "State"),
            0,
            header,
            ::select,
        )
    val timer = Timer(850, null)
    fun stop() {
        timer.stop()
        play.text = "Play"
    }
    play.isEnabled = edges.size > 1
    timer.addActionListener {
        if (dialog.index >= rows.lastIndex) stop() else dialog.change(dialog.index + 1)
    }
    play.addActionListener {
        if (timer.isRunning) stop()
        else {
            if (dialog.index == rows.lastIndex) dialog.change(0)
            play.text = "Pause"
            timer.start()
        }
    }
    try {
        if (dialog.showAndGet() && loc != null) goto(loc.path, loc.line, loc.column)
    } finally {
        stop()
    }
}

class WitnessAction : com.intellij.openapi.project.DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible =
            e.project != null &&
                e.getData(CommonDataKeys.EDITOR)?.selectionModel?.selectedText?.contains(" --> ") ==
                    true
    }

    override fun actionPerformed(e: AnActionEvent) {
        val ctx =
            BloodContext(
                e.project ?: return,
                e.getData(CommonDataKeys.EDITOR),
                e.getData(CommonDataKeys.VIRTUAL_FILE),
            )
        ctx.safe {
            ctx.graph(
                ctx.editor!!.selectionModel.selectedText ?: return@safe,
                ctx.file?.path.orEmpty(),
            )
        }
    }
}

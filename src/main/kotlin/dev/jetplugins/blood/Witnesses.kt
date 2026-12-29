package dev.jetplugins.blood

import com.intellij.openapi.ui.*
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.*

internal fun proofSummary(report: String) =
    report
        .lineSequence()
        .map { it.trim() }
        .firstOrNull {
            Regex("""^(PROVED|FAIL|UNKNOWN|SAMPLED|BOUNDED|VIOLATED)\b""").containsMatchIn(it)
        }

internal fun proofSteps(report: String) =
    report
        .lines()
        .map { it.trim() }
        .filter {
            it.matches(Regex("""\d+\. .+""")) || it.contains("-->") || it == "(cycle)"
        }

internal fun BloodContext.timeline(titleText: String, steps: List<String>, summary: String) {
    require(steps.isNotEmpty()) { "No recorded transitions." }
    object : DialogWrapper(project) {
            val list = JBList(steps)
            val message =
                JBTextArea().apply {
                    lineWrap = true
                    wrapStyleWord = true
                    rows = 4
                    isEditable = false
                }
            val prev = JButton("Previous")
            val next = JButton("Next")

            init {
                title = titleText
                list.selectionMode = ListSelectionModel.SINGLE_SELECTION
                list.accessibleContext.accessibleName = titleText
                list.addListSelectionListener {
                    val i = list.selectedIndex
                    prev.isEnabled = i > 0
                    next.isEnabled = i < steps.lastIndex
                    message.text =
                        summary +
                            "\n\n" +
                            (i + 1) +
                            " / " +
                            steps.size +
                            "    " +
                            list.selectedValue
                    list.ensureIndexIsVisible(i)
                }
                prev.addActionListener { list.selectedIndex-- }
                next.addActionListener { list.selectedIndex++ }
                list.selectedIndex = 0
                init()
            }

            override fun createActions(): Array<javax.swing.Action> = arrayOf(okAction)

            override fun getPreferredFocusedComponent() = list

            override fun createCenterPanel() =
                JPanel(BorderLayout(0, 8)).apply {
                    preferredSize = JBUI.size(770, 440)
                    add(JBScrollPane(list))
                    add(JBScrollPane(message), BorderLayout.NORTH)
                    add(
                        JPanel().apply {
                            add(prev)
                            add(next)
                        },
                        BorderLayout.SOUTH,
                    )
                }
        }
        .show()
}

internal fun BloodContext.verification() {
    fun open(raw: String) {
        val verdict = proofSummary(raw) ?: "No proof verdict supplied"
        val steps = proofSteps(raw)
        if (steps.isEmpty()) {
            details(
                "Verification",
                raw.ifBlank { "Print Spec.format_proof in your test or select its output." },
            )
            return
        }
        choose(
            "Verification",
            listOf("Step through witness", "Open state diagram", "Full report"),
        ) { op ->
            when (op) {
                "Step through witness" -> timeline("Verification", steps, verdict)
                "Open state diagram" -> {
                    val ids = linkedMapOf<String, String>()
                    fun node(label: String) =
                        if (label == "[*]") label else ids.getOrPut(label) { "s" + ids.size }
                    val arcs = steps.mapNotNull { line ->
                        val clean = line.replaceFirst(Regex("""^\d+\.\s*"""), "")
                        if (" --> " !in clean) return@mapNotNull null
                        val left = clean.substringBefore(" --> ")
                        val action =
                            left.substringAfter(" -- ", "").filter {
                                it.isLetterOrDigit() || it == ' '
                            }
                        node(left.substringBefore(" -- ")) +
                            " --> " +
                            node(clean.substringAfter(" --> ")) +
                            (if (action.isBlank()) "" else " : $action")
                    }
                    require(arcs.isNotEmpty()) { "This witness contains no state transitions." }
                    val labels =
                        ids.entries.joinToString("\n") { (name, id) ->
                            "$id : " + name.filter { it.isLetterOrDigit() || it in " -_.,()" }
                        }
                    show(
                        "Verification.md",
                        "```mermaid\nstateDiagram-v2\n" +
                            labels +
                            "\n" +
                            arcs.joinToString("\n") +
                            "\n```",
                    )
                }
                else -> show("Verification.txt", raw)
            }
        }
    }
    val selection = editor?.selectionModel?.selectedText
    if (selection != null) open(selection)
    else
        ask("Verification test filter")?.let { name ->
            json("test", "-k", name, "--show-output", failed = true) { report ->
                choose("Verification Tests", report.rows("choices").map { it.field("name") }) { test
                    ->
                    val result = report.rows("choices").first { it.field("name") == test }
                    val o =
                        result.get("observation")?.takeIf { it.isJsonObject }?.asJsonObject
                            ?: error(
                                "No report. Select a saved trace or rerun the test with output."
                            )
                    open(listOf("stdout", "stderr", "detail").joinToString("\n") { o.field(it) })
                }
            }
        }
}

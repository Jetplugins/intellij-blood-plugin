package dev.jetplugins.blood

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.*
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.*
import java.awt.event.*
import javax.swing.*
import javax.swing.table.DefaultTableModel

internal class InsightCell(right: Boolean = false) : javax.swing.table.DefaultTableCellRenderer() {
    init {
        putClientProperty("html.disable", true)
        horizontalAlignment = if (right) SwingConstants.RIGHT else SwingConstants.LEFT
    }

    override fun getTableCellRendererComponent(
        table: JTable,
        value: Any?,
        selected: Boolean,
        focused: Boolean,
        row: Int,
        column: Int,
    ): Component {
        super.getTableCellRendererComponent(table, value, selected, focused, row, column)
        border = JBUI.Borders.empty(0, 7)
        return this
    }
}

internal data class InsightRow(
    val event: String,
    val where: String,
    val description: String,
    val detail: String = description,
    val location: BloodLocation? = null,
)

internal fun BloodContext.explore(
    title: String,
    summary: String,
    rows: List<InsightRow>,
    headers: List<String> = listOf("Event", "Line", "Source"),
    selected: Int = 0,
    graphic: JComponent? = null,
    onSelect: (Int) -> Unit = {},
) {
    if (rows.isEmpty()) {
        details(title, summary)
        return
    }
    val dialog = EvidenceDialog(project, title, summary, rows, headers, selected, graphic, onSelect)
    if (dialog.showAndGet()) rows[dialog.index].location?.let { goto(it.path, it.line, it.column) }
}

internal class EvidenceDialog(
    project: Project,
    titleText: String,
    summary: String,
    private val rows: List<InsightRow>,
    headers: List<String>,
    selected: Int,
    graphic: JComponent?,
    private val onSelect: (Int) -> Unit,
) : DialogWrapper(project, true) {
    private val navigable = rows.any { it.location != null }
    private val table =
        JBTable(
            object : DefaultTableModel(headers.toTypedArray(), 0) {
                override fun isCellEditable(row: Int, column: Int) = false

                init {
                    rows.forEach { addRow(arrayOf(it.event, it.where, it.description)) }
                }
            }
        )
    val index
        get() = table.selectedRow

    private val detail = body("", 3)
    private val previous = JButton("Previous")
    private val next = JButton("Next")
    private val counter = JBLabel()
    private val panel = JPanel(BorderLayout(0, JBUI.scale(10)))

    private fun body(value: String, lines: Int) =
        JBTextArea(value, lines, 0).apply {
            font = UIUtil.getLabelFont()
            lineWrap = true
            wrapStyleWord = true
            isEditable = false
            isOpaque = false
            accessibleContext.accessibleName = "Explanation"
        }

    fun change(i: Int) {
        if (i !in rows.indices) return
        table.setRowSelectionInterval(i, i)
        table.scrollRectToVisible(table.getCellRect(i, 0, true))
    }

    init {
        title = titleText
        isResizable = true
        setOKButtonText(if (navigable) "Go to Source" else "Done")
        setCancelButtonText("Close")
        table.apply {
            accessibleContext.accessibleName = titleText + " events"
            setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
            rowHeight = JBUI.scale(28)
            setDefaultRenderer(Any::class.java, InsightCell())
            columnModel.getColumn(0).minWidth = JBUI.scale(126)
            columnModel.getColumn(0).preferredWidth = JBUI.scale(148)
            columnModel.getColumn(1).minWidth = JBUI.scale(54)
            columnModel.getColumn(1).preferredWidth = JBUI.scale(60)
            columnModel.getColumn(1).maxWidth = JBUI.scale(94)
            columnModel.getColumn(2).preferredWidth = JBUI.scale(435)
            selectionModel.addListSelectionListener {
                if (it.valueIsAdjusting || index !in rows.indices) return@addListSelectionListener
                val row = rows[index]
                previous.isEnabled = index > 0
                next.isEnabled = index < rows.lastIndex
                counter.text = "${index+1} of ${rows.size}"
                detail.text = row.detail
                detail.caretPosition = 0
                isOKActionEnabled = !navigable || row.location != null
                onSelect(index)
            }
            addMouseListener(
                object : MouseAdapter() {
                    override fun mouseClicked(e: MouseEvent) {
                        if (
                            e.clickCount == 2 &&
                                rowAtPoint(e.point) >= 0 &&
                                navigable &&
                                isOKActionEnabled
                        )
                            doOKAction()
                    }
                }
            )
        }
        previous.addActionListener { change(index - 1) }
        next.addActionListener { change(index + 1) }
        val toolbar =
            JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(6), 0)).apply {
                add(previous)
                add(next)
                add(counter)
            }
        val top =
            JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                add(
                    JBScrollPane(body(summary, 2)).apply {
                        border = JBUI.Borders.empty()
                        isOpaque = false
                        viewport.isOpaque = false
                    },
                    BorderLayout.NORTH,
                )
                if (graphic != null) add(graphic, BorderLayout.CENTER)
            }
        panel.apply {
            preferredSize = JBUI.size(720, if (graphic == null) 326 else 460)
            add(top, BorderLayout.NORTH)
            add(JBScrollPane(table), BorderLayout.CENTER)
            add(
                JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                    add(toolbar, BorderLayout.NORTH)
                    add(
                        JBScrollPane(detail).apply {
                            border = JBUI.Borders.empty(3, 6)
                            viewport.isOpaque = false
                            isOpaque = false
                        }
                    )
                },
                BorderLayout.SOUTH,
            )
        }
        if (graphic is TaskChart) graphic.chooseEvent = ::change
        init()
        change(selected.coerceIn(rows.indices))
    }

    override fun createCenterPanel() = panel

    override fun getPreferredFocusedComponent() = table

    override fun createActions() = if (navigable) super.createActions() else arrayOf(okAction)
}

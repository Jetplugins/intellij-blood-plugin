package dev.jetplugins.blood

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.dsl.builder.*
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.*
import javax.swing.table.AbstractTableModel

internal class SignatureEditor(private val fn: NameNode) : DialogWrapper(fn.project) {
    private val rows = Migration.parameters(fn).toMutableList()
    private val ownership = rows.any { it.mode.isNotEmpty() }
    private val preview = JBLabel()
    private val model =
        object : AbstractTableModel() {
            override fun getColumnCount() = if (ownership) 4 else 3

            override fun getRowCount() = rows.size

            override fun getColumnName(column: Int) =
                listOf("Name", "Type", "Value at calls", "Passing")[column]

            override fun isCellEditable(row: Int, column: Int) =
                when (column) {
                    0 -> true
                    1 -> rows[row].mode.isEmpty()
                    2 -> rows[row].original == null
                    else -> false
                }

            override fun getValueAt(row: Int, column: Int): String =
                with(rows[row]) {
                    when (column) {
                        0 -> name
                        1 -> type
                        2 -> if (original == null) value else "Keep argument"
                        else -> mode.ifEmpty { "Default" }
                    }
                }

            override fun setValueAt(input: Any?, row: Int, column: Int) {
                if (!isCellEditable(row, column)) return
                val text = input?.toString()?.trim().orEmpty()
                rows[row] =
                    with(rows[row]) {
                        when (column) {
                            0 -> copy(name = text)
                            1 -> copy(type = text)
                            else -> copy(value = text)
                        }
                    }
                fireTableRowsUpdated(row, row)
                updatePreview()
            }
        }
    private val table =
        JBTable(model).apply {
            accessibleContext.accessibleName = "Blood parameters"
            accessibleContext.accessibleDescription =
                "Edit a parameter with F2. Use Alt and the Up or Down arrow to reorder it."
            selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
            tableHeader.reorderingAllowed = false
            emptyText.text = "No parameters"
            putClientProperty("terminateEditOnFocusLost", true)
        }
    private val remove = JButton("Remove")
    private val up = JButton("Move Up")
    private val down = JButton("Move Down")

    private fun updateButtons() {
        val index = table.selectedRow
        remove.isEnabled = rows.getOrNull(index)?.mode == ""
        up.isEnabled = index > 0
        down.isEnabled = index >= 0 && index < rows.lastIndex
    }

    private fun updatePreview() {
        val text = "fn " + fn.name + rows.joinToString(", ", "(", ")") { it.declaration }
        preview.text = text
        preview.accessibleContext.accessibleName = "Proposed signature $text"
        preview.toolTipText = text
        updateButtons()
    }

    private fun select(index: Int) {
        model.fireTableDataChanged()
        if (rows.isNotEmpty()) {
            table.setRowSelectionInterval(index, index)
            table.scrollRectToVisible(table.getCellRect(index, 0, true))
        }
        updatePreview()
        table.requestFocusInWindow()
    }

    private fun move(delta: Int) {
        table.cellEditor?.stopCellEditing()
        val index = table.selectedRow
        if (index < 0 || index + delta !in rows.indices) return
        rows.add(index + delta, rows.removeAt(index))
        select(index + delta)
    }

    init {
        title = "Change Blood Signature"
        setOKButtonText("Preview Changes")
        table.selectionModel.addListSelectionListener { updateButtons() }
        remove.addActionListener {
            table.cellEditor?.stopCellEditing()
            val index = table.selectedRow
            if (index in rows.indices) {
                rows.removeAt(index)
                select(minOf(index, rows.lastIndex))
            }
        }
        up.addActionListener { move(-1) }
        down.addActionListener { move(1) }
        for ((button, key) in listOf(up to KeyEvent.VK_UP, down to KeyEvent.VK_DOWN)) {
            val stroke = KeyStroke.getKeyStroke(key, InputEvent.ALT_DOWN_MASK)
            table.registerKeyboardAction(
                { if (button.isEnabled) button.doClick(0) },
                stroke,
                JComponent.WHEN_FOCUSED,
            )
            button.toolTipText = button.text + if (button === up) " (Alt+Up)" else " (Alt+Down)"
        }
        init()
        select(0)
    }

    override fun getPreferredFocusedComponent() = table

    override fun createCenterPanel() = panel {
        row { cell(preview).align(AlignX.FILL).resizableColumn() }
        row {
            cell(JBScrollPane(table).apply { preferredSize = JBUI.size(540, 165) })
                .align(Align.FILL)
        }
            .resizableRow()
        row {
            button("Add") {
                table.cellEditor?.stopCellEditing()
                rows += Parameter(null, "", "u64", "0")
                select(rows.lastIndex)
                table.editCellAt(rows.lastIndex, 0)
                table.editorComponent?.requestFocusInWindow()
            }
            cell(remove)
            cell(up)
            cell(down)
        }
        if (ownership)
            row {
                comment("Blood checks ownership before applying changes. Passing modes stay fixed.")
            }
        row {
            comment(
                "Use Alt+↑ or Alt+↓ to reorder. New parameters need a literal value for existing calls."
            )
        }
        if (!fn.privateItem())
            row {
                comment(
                    "This function is public. Callers outside the package will need a separate update."
                )
            }
    }

    fun parameters() = rows.toList()

    override fun doValidate(): ValidationInfo? {
        table.cellEditor?.stopCellEditing()
        if (
            rows.map { it.name }.distinct().size != rows.size ||
                rows.any {
                    !valid(it.name) ||
                        it.type.isBlank() ||
                        it.original == null && it.value.isBlank()
                }
        )
            return ValidationInfo(
                "Enter unique parameter names, types and values for new arguments.",
                table,
            )
        return null
    }
}

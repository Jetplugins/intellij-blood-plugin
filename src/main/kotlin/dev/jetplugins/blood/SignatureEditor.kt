package dev.jetplugins.blood

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.dsl.builder.*
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import javax.swing.*
import javax.swing.table.AbstractTableModel

internal class SignatureEditor(private val fn: NameNode) : DialogWrapper(fn.project) {
    private val rows = Migration.parameters(fn).toMutableList()
    private val preview = JBLabel()
    private val model =
        object : AbstractTableModel() {
            override fun getColumnCount() = 3

            override fun getRowCount() = rows.size

            override fun getColumnName(column: Int) =
                listOf("Name", "Type", "Value at calls")[column]

            override fun isCellEditable(row: Int, column: Int) =
                column != 2 || rows[row].original == null

            override fun getValueAt(row: Int, column: Int): String =
                with(rows[row]) {
                    when (column) {
                        0 -> name
                        1 -> type
                        else -> if (original == null) value else "Keep argument"
                    }
                }

            override fun setValueAt(input: Any?, row: Int, column: Int) {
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
        remove.isEnabled = index >= 0
        up.isEnabled = index > 0
        down.isEnabled = index >= 0 && index < rows.lastIndex
    }

    private fun updatePreview() {
        val text = "fn " + fn.name + rows.joinToString(", ", "(", ")") { it.name + ": " + it.type }
        preview.text = text
        preview.toolTipText = text
        updateButtons()
    }

    private fun select(index: Int) {
        model.fireTableDataChanged()
        if (rows.isNotEmpty()) table.setRowSelectionInterval(index, index)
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
        row {
            comment(
                "New parameters need a literal value for existing calls. Review all affected files before applying."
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

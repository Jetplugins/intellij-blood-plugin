package dev.jetplugins.blood

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.*

class OwnershipTest : BasePlatformTestCase() {
    private val declaration =
        "namespace shop\npriv fn total(mut count: u64, move items: Vec<u64>) -> u64 { count = count * items.len()\n count }"

    private fun function() =
        myFixture.configureByText("library.blood", declaration).names().first { it.kind == "fn" }

    fun testPreserveOwnershipAcrossFiles() {
        val caller =
            myFixture.addFileToProject(
                "main.blood",
                "namespace shop\nfn calculate() { total(mut n, move xs) }",
            )
        val fn = function()
        val rows = Migration.parameters(fn)
        val changes = Migration.signature(fn, listOf(rows[1].copy(name = "lines"), rows[0]))
        assertTrue(changes.getValue(fn.containingFile).any { it.requiresCompiler })
        val result = applyEdits(declaration, changes.getValue(fn.containingFile))
        assertTrue(result.contains("total(move lines: Vec<u64>, mut count: u64)"))
        assertTrue(result.contains("lines.len()"))
        assertTrue(
            applyEdits(caller.text, changes.getValue(caller)).contains("total(move xs, mut n)")
        )
    }

    fun testCompilerRequiredEvenIfSettingsChangeDuringReview() {
        val f = function().containingFile
        assertTrue(
            runCatching { checkProposal(mapOf(f to declaration), true) }.exceptionOrNull()
                is IllegalArgumentException
        )
    }

    fun testRefuseDroppedOrRetypedMoves() {
        val fn = function()
        val rows = Migration.parameters(fn)
        for (changed in
            listOf(
                rows.take(1),
                rows.drop(1),
                listOf(rows[0], rows[1].copy(type = "str")),
                listOf(rows[0], rows[1].copy(mode = "")),
            )) {
            assertTrue(
                runCatching { Migration.signature(fn, changed) }.exceptionOrNull()
                    is IllegalArgumentException
            )
        }
    }

    fun testRefuseAliasingAndEffects() {
        for ((index, args) in
            listOf("mut x, move x", "mut n, move get()", "mut n, xs", "n, move x").withIndex()) {
            val fn =
                myFixture
                    .configureByText(
                        "f$index.blood",
                        declaration.replace("total", "total$index") +
                            "\nfn call$index() { total$index($args) }",
                    )
                    .names()
                    .first { it.kind == "fn" }
            assertTrue(
                args,
                runCatching { Migration.signature(fn, Migration.parameters(fn).reversed()) }
                    .exceptionOrNull() is IllegalArgumentException,
            )
        }
    }

    fun testKeyboardReorderingAndAccessibleDescription() {
        val editor = SignatureEditor(function())
        try {
            val table = editor.preferredFocusedComponent as JTable
            assertEquals("Blood parameters", table.accessibleContext.accessibleName)
            assertTrue(table.accessibleContext.accessibleDescription.contains("Alt"))
            assertFalse(table.isCellEditable(0, 1))
            assertFalse(table.isCellEditable(1, 3))
            assertEquals("mut", table.getValueAt(0, 3))
            fun arrow(key: Int) {
                val stroke = KeyStroke.getKeyStroke(key, InputEvent.ALT_DOWN_MASK)
                val action = table.getActionForKeyStroke(stroke)
                assertNotNull(action)
                action.actionPerformed(java.awt.event.ActionEvent(table, 0, ""))
            }
            arrow(KeyEvent.VK_UP)
            assertEquals(0, table.selectedRow)
            arrow(KeyEvent.VK_DOWN)
            assertEquals(1, table.selectedRow)
            assertEquals("move", table.getValueAt(0, 3))
            arrow(KeyEvent.VK_UP)
            assertEquals(0, table.selectedRow)
            assertEquals("count", editor.parameters().first().name)
        } finally {
            editor.close(1)
        }
    }
}

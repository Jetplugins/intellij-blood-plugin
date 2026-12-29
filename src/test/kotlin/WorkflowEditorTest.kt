package dev.jetplugins.blood

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.editor.ElementColorProvider
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class WorkflowEditorTest : BasePlatformTestCase() {
    fun testTools() {
        val tools = ActionManager.getInstance().getAction("Blood.Tools") as ActionGroup
        val children = tools.getChildren(null)
        assertEquals(7, children.size)
        assertEquals(22, children.sumOf { if (it is ActionGroup) it.getChildren(null).size else 1 })
    }

    fun testDerive() {
        myFixture.configureByText(
            "api.blood",
            "namespace app\n@derive(std.Json)\nstruct Note { value: str }",
        )
        assertTrue(
            myFixture.findAllGutters().any { it.tooltipText.orEmpty().contains("generated code") }
        )
    }

    fun testEndpoint() {
        myFixture.configureByText("api.blood", ProjectKind.HTTP.files("app").getValue("main.blood"))
        assertTrue(
            myFixture.findAllGutters().any { it.tooltipText.orEmpty().contains("HTTP request") }
        )
    }

    fun testSwatch() {
        myFixture.configureByText(
            "paint.blood",
            "namespace app\nfn f(){let c = <caret>ui.Color { r: 1.0, g: 0.0, b: 0.0, a: 1.0 }}",
        )
        val leaf = myFixture.file.findElementAt(myFixture.caretOffset)!!
        val provider =
            ElementColorProvider.EP_NAME.extensionList.filterIsInstance<UiColors>().single()
        assertEquals(java.awt.Color.RED, provider.getColorFrom(leaf))
        provider.setColorTo(leaf, java.awt.Color.BLUE)
        assertTrue(myFixture.editor.document.text.contains("b: 1.000000"))
    }
}

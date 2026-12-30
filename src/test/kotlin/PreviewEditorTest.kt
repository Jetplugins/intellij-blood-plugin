package dev.jetplugins.blood

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

class PreviewEditorTest : BasePlatformTestCase() {
    fun testGeneratedReportOpensReadOnlyInEditor() {
        val context = BloodContext(project, null, null)
        val file = context.show("Blood benchmark report.txt", "median: 12 ns\r\n")
        val manager = FileEditorManager.getInstance(project)
        try {
            assertTrue(manager.isFileOpen(file))
            assertFalse(file.isWritable)
            assertEquals("median: 12 ns\n", manager.selectedTextEditor?.document?.text)
        } finally {
            manager.closeFile(file)
        }
    }

    fun testPreviewGutterAndIntentions() {
        val code = File("samples/ui/preferences.blood").readText()
        myFixture.configureByText("preferences.blood", code.replace("fn draw(", "fn <caret>draw("))
        assertEquals(
            1,
            myFixture.findAllGutters().count {
                it.tooltipText?.contains("Preview Blood UI") == true
            },
        )
        myFixture.findSingleIntention("Preview Blood UI")
        myFixture.findSingleIntention("Create Blood UI Preview")
    }

    fun testCommentsDoNotAddPreview() {
        myFixture.configureByText(
            "plain.blood",
            "namespace plain\n/// impl ui.App<Event> for MyType\nfn draw() {}",
        )
        assertTrue(
            myFixture.findAllGutters().none { it.tooltipText?.contains("Preview Blood UI") == true }
        )
    }
}

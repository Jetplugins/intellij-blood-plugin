package dev.jetplugins.blood

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class DeriveRefreshTest : BasePlatformTestCase() {
    fun testDetect() {
        assertEquals(
            listOf("shop.Row", "api.Api"),
            derivedSymbols(
                "namespace shop\n// @derive(A) struct Fake {}\n@derive(std.Json)\npub struct Row {}\nnamespace api\n@derive(http.Api) service Api {}"
            ),
        )
    }

    fun testInvalidation() {
        val source =
            myFixture.configureByText("lib.blood", "namespace app\n@derive(std.Json)\nstruct A {}")
        val ctx = BloodContext(project, myFixture.editor, source.virtualFile)
        ctx.indexExpansion(
            "app.A",
            LightVirtualFile("exp.blood"),
            "fn load() {}",
            source.virtualFile,
        )
        val entry = project.getUserData(expansions)!!.first()
        assertTrue(entry.current())
        WriteCommandAction.runWriteCommandAction(project) {
            myFixture.editor.document.insertString(0, "// changed\n")
        }
        assertFalse(entry.current())
    }
}

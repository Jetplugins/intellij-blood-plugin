package dev.jetplugins.blood

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class WorkspaceTest : BasePlatformTestCase() {
    fun testEntryPoint() {
        myFixture.addFileToProject("main.blood", "namespace city\npub fn main() {}")
        val manifest =
            myFixture.addFileToProject("package.blood", "Package { entry: \"city.main\" }")
        val entry = PsiTreeUtil.findChildOfType(manifest, ManifestString::class.java)!!
        assertEquals("main", entry.reference?.resolve()?.text)
    }

    fun testWorkspaceMember() {
        myFixture.addFileToProject("app/package.blood", "Package { name: \"app\" }")
        val manifest =
            myFixture.addFileToProject("workspace.blood", "Workspace { members: [\"app\"] }")
        val entry = PsiTreeUtil.findChildOfType(manifest, ManifestString::class.java)!!
        assertEquals("app", (entry.reference?.resolve() as? com.intellij.psi.PsiDirectory)?.name)
    }

    fun testQualifiedName() {
        myFixture.addFileToProject("lib.blood", "namespace shop.books\npub fn price() -> u64 { 1 }")
        val main =
            myFixture.configureByText("main.blood", "namespace app\nfn f() { shop.books.price() }")
        assertEquals("lib.blood", main.names().last().reference?.resolve()?.containingFile?.name)
    }

    fun testPrivate() {
        myFixture.addFileToProject(
            "lib.blood",
            "namespace shop.books\npriv fn price() -> u64 { 1 }",
        )
        val main =
            myFixture.configureByText("main.blood", "namespace app\nfn f() { shop.books.price() }")
        assertNull(main.names().last().reference?.resolve())
    }

    fun testCrossFileRename() {
        val lib = myFixture.addFileToProject("lib.blood", "namespace app\nfn price() -> u64 { 1 }")
        myFixture.configureByText("main.blood", "namespace app\nfn f() { pr<caret>ice() }")
        myFixture.renameElementAtCaret("cost")
        assertTrue(lib.text, lib.text.contains("fn cost()"))
        assertTrue(myFixture.file.text.contains("cost()"))
    }

    fun testFormatterRetainsCommentsAndStrings() {
        val f = myFixture.configureByText("main.blood", "fn main(){\n// note\nlet x=\"a  b\"\n}")
        WriteCommandAction.runWriteCommandAction(project) {
            CodeStyleManager.getInstance(project).reformat(f)
        }
        assertTrue(f.text, f.text.contains("// note\n"))
        assertTrue(f.text, f.text.contains("\"a  b\""))
    }

    fun testMalformedTokenDoesNotHideLaterFunction() {
        val f = myFixture.configureByText("main.blood", "fn broken(\nfn another() {}")
        assertTrue(f.names().any { it.kind == "fn" && it.name == "another" })
    }
}

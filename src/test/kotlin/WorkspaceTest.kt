package dev.jetplugins.blood

import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiManager
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class WorkspaceTest : BasePlatformTestCase() {
    fun testFieldResolutionDoesNotBuildEntireWorkspace() {
        val unrelated =
            List(120) { i ->
                myFixture.addFileToProject(
                    "other$i.blood",
                    "namespace other$i\nstruct Row { id: u64 }",
                )
            }
        val model =
            myFixture.addFileToProject("model.blood", "namespace app\nstruct Row { id: u64 }")
        val caller =
            myFixture.addFileToProject(
                "use.blood",
                "namespace app\nfn read(r: Row) -> u64 { r.id }",
            )
        assertEquals(1, DeclarationIndex.named(project, "read").size)
        val trees = unrelated.map { requireNotNull(it.expressions()) }
        assertEquals(0, trees.count { it.isContentsLoaded })
        val target = caller.expressionTarget(caller.text.lastIndexOf("id"))
        assertEquals(model, target?.containingFile)
        assertEquals("field", target?.kind)
        assertEquals(0, trees.count { it.isContentsLoaded })
    }

    fun testResolutionAfterIndexingAndSiblingEdits() {
        val model =
            myFixture.addFileToProject("model.blood", "namespace app\nstruct Row { id: u64 }")
        val caller =
            myFixture.addFileToProject(
                "use.blood",
                "namespace app\nfn read(r: Row) -> u64 { r.id }",
            )
        val offset = caller.text.lastIndexOf("id")
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            assertNull(caller.expressionTarget(offset))
        }
        assertEquals(model, caller.expressionTarget(offset)?.containingFile)
        val manager = PsiDocumentManager.getInstance(project)
        val document = requireNotNull(manager.getDocument(model))
        fun replaceField(name: String) =
            WriteCommandAction.runWriteCommandAction(project) {
                document.setText("namespace app\nstruct Row { $name: u64 }")
                manager.commitDocument(document)
            }
        replaceField("other")
        assertNull(caller.expressionTarget(offset))
        replaceField("id")
        assertEquals(model, caller.expressionTarget(offset)?.containingFile)
    }

    fun testIndexedImplAndCompanion() {
        val contract =
            myFixture.addFileToProject(
                "price.blood",
                "namespace shop\ntrait Price { fn cost(x: Self) -> u64 }\nstruct Item {}",
            )
        myFixture.addFileToProject(
            "impl.blood",
            "namespace shop\nimpl Price for Item { fn cost(x: Item) -> u64 { 1 } }",
        )
        val companion =
            myFixture.addFileToProject(
                "extra.blood",
                "namespace shop\nfn Item.total(x: Item) -> u64 { 1 }",
            )
        val caller =
            myFixture.addFileToProject(
                "use.blood",
                "namespace shop\nfn read(i: Item) -> u64 { i.cost() + i.total() }",
            )
        assertEquals(contract, caller.expressionTarget(caller.text.indexOf("cost"))?.containingFile)
        assertEquals(
            companion,
            caller.expressionTarget(caller.text.indexOf("total"))?.containingFile,
        )
    }

    fun testCompletionDoesNotLoadUnrelatedFiles() {
        val other =
            myFixture.addFileToProject(
                "other.blood",
                "namespace other\nstruct Other { value: str }",
            )
        myFixture.addFileToProject(
            "model.blood",
            "namespace app\nstruct Row { id: u64, index: u64 }",
        )
        myFixture.addFileToProject(
            "helpers.blood",
            "namespace app\nfn Row.info(r: Row) -> u64 { 0 }",
        )
        myFixture.configureByText("use.blood", "namespace app\nfn read(r: Row) { r.i<caret> }")
        val tree = requireNotNull(other.expressions())
        assertFalse((other as BloodFile).isContentsLoaded)
        assertFalse(tree.isContentsLoaded)
        myFixture.completeBasic()
        val names = myFixture.lookupElementStrings.orEmpty()
        assertTrue(names.toString(), names.containsAll(listOf("id", "index", "info")))
        assertFalse(other.isContentsLoaded)
        assertFalse(tree.isContentsLoaded)
    }

    fun testNamespaceCompletionAcrossFiles() {
        myFixture.addFileToProject(
            "lib.blood",
            "namespace store.ui\npub fn show() {}\npub fn share() {}",
        )
        myFixture.configureByText("use.blood", "namespace app\nfn run() { store.ui.sh<caret> }")
        myFixture.completeBasic()
        val names = myFixture.lookupElementStrings.orEmpty()
        assertTrue(names.toString(), names.containsAll(listOf("show", "share")))
    }

    fun testSelectiveCompletionSkipsFilesInTheSameNamespace() {
        val other = myFixture.addFileToProject("other.blood", "namespace catalog\npub fn list() {}")
        myFixture.addFileToProject(
            "model.blood",
            "namespace catalog\npub fn rareMatch() {}\npub fn rareMore() {}\npriv fn rareMissing() {}",
        )
        myFixture.configureByText("use.blood", "namespace app\nfn run() { catalog.raM<caret> }")
        val tree = requireNotNull(other.expressions())
        assertFalse((other as BloodFile).isContentsLoaded)
        assertFalse(tree.isContentsLoaded)
        myFixture.completeBasic()
        val names = myFixture.lookupElementStrings.orEmpty()
        assertTrue(names.toString(), names.containsAll(listOf("rareMatch", "rareMore")))
        assertFalse(names.contains("rareMissing"))
        assertFalse(other.isContentsLoaded)
        assertFalse(tree.isContentsLoaded)
    }

    fun testUnqualifiedCompletionMergesEditedFileWithIndexedNames() {
        myFixture.addFileToProject("lib.blood", "namespace app\nfn readIndex() {}")
        myFixture.configureByText(
            "use.blood",
            "namespace app\nfn readLocal() {}\nfn run() { read<caret> }",
        )
        myFixture.completeBasic()
        val names = myFixture.lookupElementStrings.orEmpty()
        assertTrue(names.toString(), names.containsAll(listOf("readLocal", "readIndex")))
    }

    fun testIndexedCompletionLoadsOnlyRequestedDocumentation() {
        val library =
            myFixture.addFileToProject(
                "lib.blood",
                "namespace shop\n/// Total cost\npub fn price(n: u64) -> u64 { n }\npub fn reset() {}",
            )
        val tree = requireNotNull(library.expressions())
        myFixture.configureByText("use.blood", "namespace app\nfn run() { shop.<caret> }")
        val items = myFixture.completeBasic()
        val price = items.single { it.lookupString == "price" }
        val label = LookupElementPresentation()
        price.renderElement(label)
        assertEquals("(n: u64)", label.tailText)
        assertEquals("u64", label.typeText)
        assertFalse(tree.isContentsLoaded)
        assertFalse((library as BloodFile).isContentsLoaded)
        val docs = Documentation()
        val declaration =
            requireNotNull(
                docs.getDocumentationElementForLookupItem(
                    PsiManager.getInstance(project),
                    price.`object`,
                    myFixture.file,
                )
            )
        assertEquals(library, declaration.containingFile)
        assertTrue(docs.generateDoc(declaration, null).orEmpty().contains("Total cost"))
        myFixture.lookup.currentItem = price
        myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
        myFixture.checkResult("namespace app\nfn run() { shop.price(<caret>) }")
    }

    fun testCompletionReflectsChangedDeclaration() {
        val lib =
            myFixture.addFileToProject(
                "lib.blood",
                "namespace shop\nfn oldName() {}\nfn helper() {}",
            )
        myFixture.configureByText("use.blood", "namespace app\nfn run() { shop.<caret> }")
        myFixture.completeBasic()
        assertTrue("oldName" in myFixture.lookupElementStrings.orEmpty())
        LookupManager.getInstance(project).hideActiveLookup()
        val manager = PsiDocumentManager.getInstance(project)
        val document = requireNotNull(manager.getDocument(lib))
        WriteCommandAction.runWriteCommandAction(project) {
            document.setText("namespace shop\nfn updated() {}\nfn helper() {}")
            manager.commitDocument(document)
        }
        val items = myFixture.completeBasic()
        assertFalse(items.any { it.lookupString == "oldName" })
        myFixture.lookup.currentItem = items.single { it.lookupString == "updated" }
        myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
        myFixture.checkResult("namespace app\nfn run() { shop.updated()<caret> }")
    }

    fun testUsageCountsFollowEditsInOtherFiles() {
        val file = myFixture.addFileToProject("lib.blood", "namespace app\nfn compute() {}")
        val caller = myFixture.addFileToProject("caller.blood", "namespace app\nfn run() {}")
        val provider = UsageCounts()
        val target = file.names().single { it.name == "compute" }
        val manager = PsiDocumentManager.getInstance(project)
        val document = requireNotNull(manager.getDocument(caller))
        fun edit(body: String) =
            WriteCommandAction.runWriteCommandAction(project) {
                document.setText("namespace app\nfn run() { $body }")
                manager.commitDocument(document)
            }
        assertNull(provider.getHint(target, file))
        edit("compute()")
        assertEquals("1 usage", provider.getHint(target, file))
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            assertNull(provider.getHint(target, file))
        }
        assertEquals("1 usage", provider.getHint(target, file))
        edit("compute()\ncompute()")
        assertEquals("2 usages", provider.getHint(target, file))
        edit("")
        assertNull(provider.getHint(target, file))
    }

    fun testServerConfigurationIgnoresUnrelatedSettings() {
        val settings = Settings()
        val initial = settings.serverConfiguration()
        settings.lint = true
        settings.adapter = "lldb"
        settings.formatter = "format"
        assertEquals(initial, settings.serverConfiguration())
        settings.compiler = "/opt/blood"
        val changed = settings.serverConfiguration()
        assertFalse(initial == changed)
        settings.serverArgs = "--verbose"
        assertFalse(changed == settings.serverConfiguration())
        settings.server = false
        assertNull(settings.serverConfiguration())
    }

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

package dev.jetplugins.blood

import com.intellij.application.options.CodeStyle
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.*
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Files

class AdvancedTest : BasePlatformTestCase() {
    private fun file(source: String) = myFixture.configureByText("main.blood", source)

    private fun first(source: String) = file(source).names().first { it.kind == "fn" }

    private val pricing =
        "namespace shop\npriv fn total(price: u64, qty: u64) -> u64 { price * qty }"
    private val call = "namespace shop\nfn invoice() -> u64 { total(12, 2) }"

    private fun rejected(block: () -> Unit) {
        try {
            block()
            fail("Expected conflict")
        } catch (_: IllegalArgumentException) {}
    }

    fun testMigrateCallerAndDeclaration() {
        val other = myFixture.addFileToProject("invoice.blood", call)
        val fn = first(pricing)
        val params = Migration.parameters(fn)
        val edits =
            Migration.signature(
                fn,
                listOf(
                    params.last(),
                    params.first().copy(name = "cost"),
                    Parameter(null, "tax", "u64", "0"),
                ),
            )
        assertEquals(
            "namespace shop\npriv fn total(qty: u64, cost: u64, tax: u64) -> u64 { cost * qty }",
            applyEdits(pricing, edits.getValue(fn.containingFile)),
        )
        assertEquals(call.replace("(12, 2)", "(2, 12, 0)"), applyEdits(call, edits.getValue(other)))
    }

    fun testRefuseUsedParameter() {
        val fn = first(pricing)
        rejected { Migration.signature(fn, Migration.parameters(fn).drop(1)) }
    }

    fun testRemoveUnusedParameter() {
        val fn = first(pricing.replace(" * qty", "") + "\n" + call.substringAfter('\n'))
        val edits = Migration.signature(fn, Migration.parameters(fn).take(1))
        assertTrue(applyEdits(fn.containingFile.text, edits.values.single()).contains("total(12)"))
    }

    fun testDuplicateParameter() {
        val fn = first(pricing)
        rejected {
            Migration.signature(fn, Migration.parameters(fn).map { it.copy(name = "cost") })
        }
    }

    fun testKeepNestedTypes() {
        val fn = first("priv fn f(m: Map<str, Vec<u64>>, x: bool) { }")
        assertEquals(listOf("Map<str, Vec<u64>>", "bool"), Migration.parameters(fn).map { it.type })
    }

    fun testArgumentsWithCommas() {
        val fn = first("priv fn f(name: str, qty: u64) {}\nfn main(){ f(\"blue, pink\", 3) }")
        val edits = Migration.signature(fn, Migration.parameters(fn).reversed())
        assertTrue(
            applyEdits(fn.containingFile.text, edits.values.single())
                .contains("f(3, \"blue, pink\")")
        )
    }

    fun testCallHierarchy() {
        val other = myFixture.addFileToProject("invoice.blood", call)
        val fn = first(pricing)
        assertEquals(listOf("invoice"), CallGraph.callers(fn).map { it.name })
        assertEquals(listOf(fn), CallGraph.callees(other.names().first { it.name == "invoice" }))
    }

    fun testStaleSiblingDoesNotPartiallyApply() {
        val other = myFixture.addFileToProject("invoice.blood", call)
        val fn = first(pricing)
        val files =
            Migration.signature(fn, Migration.parameters(fn).reversed()).map {
                Proposal(it.key, it.value)
            }
        val doc = PsiDocumentManager.getInstance(project).getDocument(other)!!
        WriteCommandAction.runWriteCommandAction(project) { doc.insertString(0, "// changed\n") }
        rejected { commitEdits("Test", files) }
        assertEquals(pricing, myFixture.editor.document.text)
    }

    fun testMovePreservesDocAndAttributes() {
        val to = myFixture.addFileToProject("types.blood", "namespace cart\n")
        val from =
            file("namespace cart\n/// A unit\n@derive(Copy)\npub struct Unit { price: u64 }\n")
        val n = from.names().single { it.kind == "struct" }
        val edits = Structure.move(n, to)
        assertEquals("namespace cart\n", applyEdits(from.text, edits.getValue(from)))
        assertTrue(
            applyEdits(to.text, edits.getValue(to))
                .contains("/// A unit\n@derive(Copy)\npub struct Unit")
        )
    }

    fun testMoveRefusesDifferentNamespace() {
        val target = myFixture.addFileToProject("lib.blood", "namespace other\n")
        rejected { Structure.move(first(pricing), target) }
    }

    fun testMoveRefusesCollision() {
        val target = myFixture.addFileToProject("lib.blood", pricing)
        rejected { Structure.move(first(pricing), target) }
    }

    fun testTraitExtraction() {
        val source =
            file(
                "namespace shop\npub struct Row { price: u64 }\npub fn Row.total(r: Row) -> u64 {r.price}"
            )
        val n = source.names().first { it.kind == "struct" }
        val updated = applyEdits(source.text, Structure.extractTrait(n, "Price").getValue(source))
        assertTrue(updated.contains("fn total(r: Self) -> u64"))
        assertTrue(updated.contains("impl Price for Row"))
        assertTrue(updated.contains("Row.total(r)"))
        assertNull(PsiTreeUtil.findChildOfType(file(updated), PsiErrorElement::class.java))
    }

    fun testSafeDeleteDeclaration() {
        val fn = first("/// Helper\npriv fn unused() {}\nfn main() {}")
        val range = deletableRange(fn)!!
        assertEquals(
            "fn main() {}",
            fn.containingFile.text.removeRange(range.startOffset, range.endOffset),
        )
    }

    fun testNoDeleteWithCrossFileUse() {
        myFixture.addFileToProject("invoice.blood", call)
        assertNull(deletableRange(first(pricing)))
    }

    fun testNoDeletePublic() {
        assertNull(deletableRange(first("pub fn hello() {}")))
    }

    fun testNestedMemberInference() {
        val f =
            file(
                "struct Address { city: str }\nstruct User { address: Address }\nfn f(){let u = User { }\nu.address.city}"
            )
        assertEquals("field", (f.names().last().reference?.resolve() as? NameNode)?.kind)
    }

    fun testInferredMethod() {
        val f =
            file(
                "struct Row { value: u64 }\nfn make() -> Row {Row {value: 3}}\nfn Row.get(r: Row) -> u64 {r.value}\nfn main(){let row = make()\nrow.get()}"
            )
        assertEquals("fn", (f.names().last().reference?.resolve() as? NameNode)?.kind)
    }

    fun testPackagePrivate() {
        myFixture.addFileToProject("one/package.blood", "Package {}")
        myFixture.addFileToProject("one/source.blood", pricing)
        myFixture.addFileToProject("two/package.blood", "Package {}")
        val invoice = myFixture.addFileToProject("two/main.blood", call)
        assertNull(invoice.names().last().reference?.resolve())
    }

    fun testWorkspaceGlobs() {
        for (name in listOf("a", "b")) myFixture.addFileToProject(
            "apps/" + name + "/package.blood",
            "Package {}",
        )
        myFixture.addFileToProject("apps/ignored/notes.txt", "")
        val f = myFixture.addFileToProject("workspace.blood", "Workspace { members: [\"apps/*\"] }")
        val ref =
            PsiTreeUtil.findChildOfType(f, ManifestString::class.java)!!.reference
                as PsiPolyVariantReference
        assertEquals(
            setOf("a", "b"),
            ref.multiResolve(false).map { (it.element as PsiDirectory).name }.toSet(),
        )
    }

    fun testInterpolation() {
        val f = file("fn greet(who: str) -> str { \"hi \$who, \$\$who, \${who}\" }")
        val refs = PsiTreeUtil.findChildOfType(f, ManifestString::class.java)!!.references
        assertEquals(2, refs.size)
        assertTrue(refs.all { (it.resolve() as NameNode).name == "who" })
    }

    fun testRawAndBlockStrings() {
        val f = file("fn text(){r\"\$literal\"\nb\"bytes\"\n\"\"\"\nhello\n\"\"\"}")
        val literals = PsiTreeUtil.findChildrenOfType(f, ManifestString::class.java)
        assertEquals(3, literals.size)
        assertTrue(literals.all { it.references.isEmpty() })
    }

    fun testLibraryDocumentation() {
        val dir = Files.createTempDirectory("blood std").toFile()
        try {
            val index = dir.resolve("share/skill/std.sig")
            index.parentFile.mkdirs()
            index.writeText("# comment\nfn std.io.write(data: Vec<u8>)")
            project.tools().compiler = dir.resolve("blood").path
            val symbol =
                file("fn main(){std.io.write()}").names().last().reference?.resolve()
                    as LibrarySymbol
            assertTrue(symbol.canNavigate())
            assertEquals("std.io.write", symbol.entry.qualifiedName)
            assertEquals(1, symbol.entry.line)
            assertTrue(Documentation().generateDoc(symbol, null)!!.contains("Vec&lt;u8&gt;"))
        } finally {
            project.tools().compiler = ""
            dir.deleteRecursively()
        }
    }

    fun testReadOnlyDefinition() {
        val symbol = "std.text.contains"
        val data =
            """{"ok":true,"name":"std.text.contains","text":"/// Résumé\r\nfn contains() {}"}"""
        val virtualFile = requireNotNull(definitionFile(symbol, data))
        assertFalse(virtualFile.isWritable)
        assertEquals("std.text.contains.blood", virtualFile.name)
        assertEquals(BloodFileType, virtualFile.fileType)
        assertEquals("/// Résumé\nfn contains() {}", virtualFile.content.toString())
        assertNull(definitionFile("std.text.other", data))
    }

    fun testInvalidDefinitionFallsBackToIndex() {
        for (data in
            listOf(
                "",
                "no definition",
                "[]",
                """{"ok":false}""",
                """{"ok":true,"name":"a","text":null}""",
                """{"ok":true,"name":"a","text":[]}""",
                """{"ok":true,"name":"a","text":" "}""",
            )) assertNull(definitionFile("a", data))
    }

    fun testStyle() {
        val f = file("fn f(a:u64,b:u64){let sum=a+b}")
        val style = CodeStyle.getSettings(f).getCommonSettings(Blood)
        val old = style.SPACE_AROUND_ADDITIVE_OPERATORS
        try {
            style.SPACE_AROUND_ADDITIVE_OPERATORS = false
            WriteCommandAction.runWriteCommandAction(project) {
                CodeStyleManager.getInstance(project).reformat(f)
            }
            assertTrue(f.text, f.text.contains("sum = a+b"))
        } finally {
            style.SPACE_AROUND_ADDITIVE_OPERATORS = old
        }
    }
}

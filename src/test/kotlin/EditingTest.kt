package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.jetplugins.blood.generated.BloodTypes as T

class EditingTest : BasePlatformTestCase() {
    private fun file(text: String) = myFixture.configureByText("main.blood", text)

    fun testNestedCallHint() {
        val f =
            file(
                "fn total(cost: u64, weights: Map<str, u64>) -> u64 {cost}\nfn invoice(){total(sum(1,2), prices)}"
            )
        val group = f.names().first { it.name == "total" && it.kind == null }.nextCode()!!
        val provider = ParameterHints()
        assertEquals(T.ARGUMENTS, group.node.elementType)
        assertEquals(listOf("cost: u64", "weights: Map<str, u64>"), provider.hints(group))
        assertEquals(0, provider.index(group, f.text.indexOf("2)")))
        assertEquals(1, provider.index(group, f.text.indexOf("prices")))
    }

    fun testImplicitReceiver() {
        val f =
            file(
                "struct Row { price: u64 }\nfn Row.scale(r: Row, n: u64) -> u64 {r.price*n}\nfn f(r: Row){r.scale(2)}"
            )
        val args = f.names().last().nextCode()!!
        assertEquals(listOf("n: u64"), ParameterHints().hints(args))
    }

    fun testStatementExtraction() {
        val source =
            "fn invoice(qty: u64) -> u64 {\n    let base: u64 = qty * 3\n    let taxed: u64 = base + 1\n    taxed\n}"
        val selected = TextRange(source.indexOf("let"), source.lastIndexOf("\n    taxed"))
        val result =
            applyEdits(source, Transform.extract(file(source), selected, "subtotal", true, false))
        assertTrue(result, result.contains("priv fn subtotal(qty: u64) -> u64"))
        assertTrue(result, result.contains("let taxed: u64 = base + 1\n    taxed\n}"))
        assertTrue(result, result.contains("let taxed: u64 = subtotal(qty)"))
    }

    fun testMultipleLiveResults() {
        val source = "fn f() -> u64 {\n    let a: u64 = 1\n    let b: u64 = 2\n    a+b\n}"
        val selected = TextRange(source.indexOf("let"), source.lastIndexOf("\n    a+b"))
        assertTrue(
            runCatching { Transform.extract(file(source), selected, "split", true, false) }
                .isFailure
        )
    }

    fun testUnusedBindingFix() {
        myFixture.enableInspections(UnusedBindingInspection())
        file("fn f(){\n    let unu<caret>sed = 3\n}")
        myFixture.launchAction(myFixture.findSingleIntention("Remove unused literal binding"))
        assertEquals("fn f(){\n}", myFixture.file.text)
    }

    fun testUnusedBindingDoesNotRemoveCalls() {
        myFixture.enableInspections(UnusedBindingInspection())
        file("fn f(){\n    let unused = run()\n}")
        assertTrue(
            myFixture.doHighlighting().none { it.description?.startsWith("Unused binding") == true }
        )
    }

    fun testMissingEntry() {
        myFixture.enableInspections(ManifestInspection())
        myFixture.configureByText("package.blood", "Package { entry: \"sample.missing\" }")
        assertTrue(
            myFixture.doHighlighting().any {
                it.description == "Cannot find the package entry function"
            }
        )
    }

    fun testUnknownMemberGlob() {
        myFixture.enableInspections(ManifestInspection())
        myFixture.configureByText("workspace.blood", "Workspace { members: [\"missing/*\"] }")
        assertTrue(
            myFixture.doHighlighting().any { it.description == "No matching workspace files" }
        )
    }

    fun testTraitHierarchy() {
        val f =
            file(
                "namespace graph\npub trait Cost { fn price(r: Self) -> u64 }\npub struct Item { amount: u64 }\nimpl Cost for Item { fn price(r: Item) -> u64 { r.amount } }"
            )
        val trait = f.names().single { it.kind == "trait" }
        val item = f.names().single { it.kind == "struct" }
        assertEquals(listOf(item), Conformance.children(trait))
        assertEquals(listOf(trait), Conformance.parents(item))
        val methods = f.names().filter { it.kind == "fn" }
        assertEquals(listOf(methods.last()), Conformance.implementations(methods.first()))
    }

    fun testImplementationsOutsideDeclarationFile() {
        val types =
            myFixture.addFileToProject(
                "catalog.blood",
                "namespace cost\npub trait Cost {fn price(r: Self) -> u64}\nstruct Product { amount:u64 }",
            )
        file("namespace cost\nimpl Cost for Product { fn price(r: Product) -> u64 { r.amount } }")
        val trait = types.names().first { it.kind == "trait" }
        assertEquals(listOf("Product"), Conformance.implementations(trait).map { it.name })
    }
}

package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.containers.MultiMap

class ExpressionFeaturesTest : BasePlatformTestCase() {
    private fun parse(source: String) = myFixture.configureByText("functions.blood", source)

    fun testSourceNavigation() {
        val f =
            myFixture.addFileToProject(
                "property.blood",
                "namespace check\nprop \"handles + fractions\"(n: u64) { assert n == n }",
            )
        val key = testUrl("check.handles + fractions")
        val loc =
            BloodTestLocator.getLocation(
                    "blood-test",
                    key.substringAfter("://"),
                    project,
                    GlobalSearchScope.projectScope(project),
                )
                .single()
        assertEquals(f, loc.psiElement.containingFile)
        assertEquals("prop", loc.psiElement.firstChild.text)
        assertTrue(
            TestReport.messages(
                    """{"choices":[{"name":"check.handles + fractions","observation":null,"cached":true}]}"""
                )
                .first()
                .contains(key)
        )
        assertTrue(Symbols().getNames(project, false).none { ':' in it })
    }

    fun testPinAndNamespace() {
        assertEquals("0.0.19", toolchainPin("""Workspace { toolchain: "0.0.19", members: [] }"""))
        assertEquals(
            "0.0.19",
            toolchainPin("""Workspace { members: ["lib/*"], toolchain: "0.0.19" }"""),
        )
        assertNull(toolchainPin("""Package { deps: [Dep { toolchain: "0.0.19" }] }"""))
        assertNull(toolchainPin("""// toolchain: "0.0.19" """))
        assertNull(toolchainPin("""toolchain: "../../unsafe" """))
        myFixture.addFileToProject("app/package.blood", "Package { name: \"demo\" }")
        val a = myFixture.addFileToProject("app/src/foo.blood", "namespace demo.r#test\nfn f(){}")
        assertEquals("demo.r#test", bloodNamespace(a.virtualFile.parent))
    }

    fun testRawAndContextualNames() {
        val src =
            "namespace demo\nfn f(r#if: u64, where: u64) -> u64 { let layer = where\n r#if + layer }"
        val f = parse(src)
        for (tree in f.viewProvider.allFiles) assertNull(
            PsiTreeUtil.findChildOfType(tree, PsiErrorElement::class.java)
        )
        assertEquals("parameter", f.names().last { it.text == "r#if" }.target()?.kind)
        assertEquals("let", f.names().last().target()?.kind)
        assertTrue(valid("where"))
        assertTrue(valid("r#if"))
    }

    fun testCapturedNameRejected() {
        val f = parse("fn f(start: u64) -> u64 { let end = 10u64\n end + start }")
        val conflicts = MultiMap<PsiElement, String>()
        f.names().first { it.name == "start" }.semanticConflicts("end", conflicts)
        assertFalse(conflicts.isEmpty)
    }

    fun testUnrelatedLocalAllowed() {
        val f = parse("fn f(start: u64) -> u64 { start }\nfn g(end: u64) -> u64 { end }")
        val conflicts = MultiMap<PsiElement, String>()
        Rename().findExistingNameConflicts(f.names().first { it.name == "start" }, "end", conflicts)
        assertTrue(conflicts.isEmpty)
    }

    fun testIndexing() {
        val file =
            parse("struct Wrap<T> { item: T }\nfn code(w: Wrap<u64>) -> u64 { w.it<caret>em }")
        com.intellij.testFramework.DumbModeTestUtils.runInDumbModeSynchronously(project) {
            val use = file.names().last()
            val html = Documentation().generateDoc(use.target()!!, use)!!
            assertTrue(html, html.contains("Type at usage <code>u64"))
            val result = myFixture.completeBasic()
            assertTrue(
                result?.any { it.lookupString == "item" }
                    ?: myFixture.editor.document.text.endsWith("w.item }")
            )
        }
    }

    fun testFieldDelete() {
        val f = parse("struct Point { x: u64, y: u64 }")
        val edits = requireNotNull(f.names().last { it.name == "y" }.safeRemoval())
        val expected = applyEdits(f.text, edits)
        assertFalse(expected.contains("y:"))
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            f.names().last { it.name == "y" }.delete()
        }
        assertEquals(expected, f.text)
    }

    fun testDeleteParameterAndCompanion() {
        val f = parse("struct Item {}\npriv fn Item.value(item: Item, extra: u64) -> u64 { 1 }\n")
        val edits = requireNotNull(f.names().single { it.name == "extra" }.safeRemoval())
        assertFalse(applyEdits(f.text, edits).contains("extra"))
        assertNotNull(f.names().first { it.name == "value" }.safeRemoval())
    }

    fun testKeepUsedField() {
        val f = parse("struct Point { x: u64 }\nfn f(p: Point) -> u64 { p.x }")
        assertNull(f.names().first { it.kind == "field" }.safeRemoval())
    }

    fun testKeepArgument() {
        val f = parse("fn f(n: u64) -> u64 { 0 }\nfn g() -> u64 { f(1) }")
        assertNull(f.names().first { it.kind == "parameter" }.safeRemoval())
    }

    fun testExpressionErrorInEditor() {
        val source = "fn broken(n: u64) -> u64 { n + }"
        val file = parse(source)
        assertNotNull(PsiTreeUtil.findChildOfType(file.expressions(), PsiErrorElement::class.java))
        val errors = myFixture.doHighlighting(com.intellij.lang.annotation.HighlightSeverity.ERROR)
        assertTrue(errors.toString(), errors.any { it.startOffset >= source.indexOf('+') })
    }

    fun testCompletionInsideExpression() {
        parse(
            "struct Wrap<T> { item: T, index: u64 }\nfn code(w: Wrap<u64>) -> str { \"value: \${w.i<caret>}\" }"
        )
        myFixture.completeBasic()
        assertTrue(myFixture.lookupElementStrings.orEmpty().containsAll(listOf("item", "index")))
    }

    fun testGenericDocsAndInterpolation() {
        val f =
            parse(
                "struct Wrap<T> { item: T }\nfn code(w: Wrap<u64>) -> str { \"value: \${w.item}\" }"
            )
        val literal = PsiTreeUtil.findChildOfType(f, ManifestString::class.java)!!
        assertEquals(
            listOf("w", "item"),
            literal.references.map { it.rangeInElement.substring(literal.text) },
        )
        assertEquals("field", (literal.references.last().resolve() as NameNode).kind)
        val sample = parse("struct Wrap<T> { item: T }\nfn code(w: Wrap<u64>) -> u64 { w.item }")
        val use = sample.names().last()
        val html = Documentation().generateDoc(use.target()!!, use)!!
        assertTrue(html, html.contains("Type at usage <code>u64"))
    }

    fun testSafeDuplicates() {
        val f = parse("fn value(x: u64) -> u64 {\n    (x + 1) * (x + 1)\n}")
        val range = TextRange.from(f.text.indexOf("x + 1"), 5)
        val all = f.extractionPlan(range, "amount", false, true)
        assertEquals(3, all.size)
        val out = applyEdits(f.text, all)
        assertEquals(out, 3, Regex("amount").findAll(out).count())
    }

    fun testCompanionExtraction() {
        val f =
            parse(
                "struct Wallet { cost: u64 }\nfn Wallet.total(w: Wallet) -> u64 {\n    w.cost + 1\n}"
            )
        val range = TextRange.from(f.text.indexOf("w.cost"), 10)
        val out = applyEdits(f.text, f.extractionPlan(range, "addOne", true))
        assertTrue(out, out.contains("Wallet.addOne"))
    }

    fun testEffectPlan() {
        val f =
            parse(
                "fn read(n: u64) -> u64 needs { Clock } fails { Problem } { n }\nfn run(n: u64) -> u64 needs { Clock } fails { Problem } {\n    read(n)?\n}"
            )
        val range = TextRange.from(f.text.lastIndexOf("read"), 8)
        val edits = f.extractionPlan(range, "fetch", true)
        val out = applyEdits(f.text, edits)
        assertTrue(out, edits.any { it.requiresCompiler } && out.contains("fetch(n)?"))
    }
}

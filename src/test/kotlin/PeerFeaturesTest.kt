package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

class PeerFeaturesTest : BasePlatformTestCase() {
    private fun file(s: String) = myFixture.configureByText("sample.blood", s)

    fun testDottedNamespace() {
        myFixture.addFileToProject("ui/package.blood", "Package { name: \"shop.ui\" }")
        val f = myFixture.addFileToProject("ui/src/view.blood", "")
        assertEquals("shop.ui", bloodNamespace(f.virtualFile.parent))
    }

    fun testTemplate() {
        val t =
            com.intellij.ide.fileTemplates.FileTemplateManager.getInstance(project)
                .getInternalTemplate("Blood File")
        assertTrue(t.getText(mapOf("NAMESPACE" to "shop.gui")).startsWith("namespace shop.gui"))
    }

    fun testContinueDocs() {
        file("    /// cost<caret>")
        myFixture.type('\n')
        myFixture.checkResult("    /// cost\n    /// <caret>")
    }

    fun testBraceIndent() {
        file("fn f(){<caret>}")
        myFixture.type('\n')
        myFixture.checkResult("fn f(){\n    <caret>\n}")
    }

    fun testQuotePair() {
        file("fn f(){ let text = <caret> }")
        myFixture.type('"')
        myFixture.checkResult("fn f(){ let text = \"<caret>\" }")
    }

    fun testMarkdownSafe() {
        val n = file("/// **Returns** a `u64` <script>\nfn cost() -> u64 { 0 }").names().first()
        val html = Documentation().generateDoc(n, null)!!
        assertTrue(
            html,
            html.contains("<b>Returns</b>") &&
                html.contains("<code>u64</code>") &&
                !html.contains("<script>"),
        )
    }

    fun testDocEscapes() {
        val f = file("fn f(x: str){ \"value: \${format(\"\$x\")}\" }")
        val str = PsiTreeUtil.findChildrenOfType(f, ManifestString::class.java).single()
        assertEquals(
            listOf("format", "x"),
            str.references.map { it.rangeInElement.substring(str.text) },
        )
        assertEquals("x", (str.references.last().resolve() as NameNode).name)
        assertEquals(1, StringScan("\"bad\\q\"").apply { quoted(0) }.invalid.size)
    }

    fun testColors() {
        val page = BloodColors()
        assertTrue(page.attributeDescriptors.size >= 12)
        assertTrue(page.attributeDescriptors.all { it.key.externalName.startsWith("BLOOD_") })
        assertEquals(
            page.attributeDescriptors.size,
            page.attributeDescriptors.map { it.key }.toSet().size,
        )
    }

    fun testNativeOutline() {
        val f =
            file(
                "namespace shop\nstruct Row { cost: u64 }\nfn total(){ let n=1 }\ntest \"ok\" {assert true}"
            )
        val outline = OutlineNode(f)
        assertEquals(4, outline.children.size)
        val field = outline.children[1].children.single().presentation
        assertEquals("cost", field.presentableText)
        assertEquals("u64", field.locationString)
        assertEquals("()", outline.children[2].presentation.locationString)
        assertNotNull(outline.children[2].presentation.getIcon(false))
        val body = f.names().single { it.kind == "fn" }.body()!!
        assertEquals("total", BloodCrumbs().getElementInfo(body))
    }

    fun testUsages() {
        val f = file("fn sum(){}\nfn calc(){ sum()\n sum() }")
        val count = UsageCounts()
        assertEquals("2 usages", count.getHint(f.names().first(), f))
        assertNull(count.getHint(f.names().first { it.name == "calc" }, f))
    }

    fun testIndexedResolution() {
        val f = myFixture.addFileToProject("lib.blood", "namespace store\nfn external(){}")
        val caller = file("namespace store\nfn use(){external()}")
        assertEquals(f, DeclarationIndex.named(project, "external").single().containingFile)
        assertEquals(f, caller.names().last().reference?.resolve()?.containingFile)
    }

    fun testChainedGeneric() {
        val f =
            file(
                "struct Item { price: u64 }\nstruct Bag<T> { value: T }\nfn get() -> Bag<Item> { todo() }\nfn amount(){get().value.price}"
            )
        assertEquals("field", (f.names().last().reference?.resolve() as? NameNode)?.kind)
    }

    fun testGenericParameterField() {
        val f =
            file(
                "struct Item { price: u64 }\nstruct Bag<T> { value: T }\nfn amount(b: Bag<Item>){b.value.price}"
            )
        assertEquals("field", (f.names().last().reference?.resolve() as? NameNode)?.kind)
    }

    fun testLeadingDot() {
        val f = file("enum Color { Red, Green }\nfn color() -> Color { .Green }")
        assertEquals("variant", (f.names().last().reference?.resolve() as? NameNode)?.kind)
    }

    fun testVariantCompletion() {
        file("enum Color { Red, Green }\nfn color() -> Color { .<caret> }")
        myFixture.completeBasic()
        assertTrue(myFixture.lookupElementStrings.orEmpty().containsAll(listOf("Red", "Green")))
    }

    fun testLiteralCompletion() {
        file("struct Product { price: u64, quantity: u64 }\nfn build(){Product { <caret> }}")
        myFixture.completeBasic()
        assertTrue(
            myFixture.lookupElementStrings.orEmpty().containsAll(listOf("price", "quantity"))
        )
    }

    fun testQualifiedPattern() {
        val f = file("fn f(x: Option<u64>){if x is Option.Some(n) {assert n==1}}")
        assertEquals("pattern", (f.names().last().reference?.resolve() as? NameNode)?.kind)
    }

    fun testFieldRename() {
        file("struct Entry { co<caret>st: u64 }\nfn f(cost: u64) { Entry { cost } }")
        myFixture.renameElementAtCaret("price")
        myFixture.checkResult(
            "struct Entry { price: u64 }\nfn f(cost: u64) { Entry { price: cost } }"
        )
    }

    fun testLocalRenameKeepsLabel() {
        file("struct Entry { cost: u64 }\nfn f(co<caret>st: u64) { Entry { cost } }")
        myFixture.renameElementAtCaret("price")
        myFixture.checkResult(
            "struct Entry { cost: u64 }\nfn f(price: u64) { Entry { cost: price } }"
        )
    }

    fun testService() {
        val f =
            file(
                "service Clock { fn now() -> u64 }\nlayer Local: Clock { fn now() -> u64 {1} }\nfn f(){ Clock.now() }"
            )
        val op = f.names().first { it.name == "now" }
        assertEquals(op, f.names().last().reference?.resolve())
        assertEquals(2, op.operationGroup().size)
    }

    fun testRenameImplementations() {
        file(
            "trait Price { fn co<caret>st(x: Self) -> u64 }\nstruct Item {}\nimpl Price for Item { fn cost(x: Item) -> u64 { 1 } }"
        )
        myFixture.renameElementAtCaret("total")
        assertEquals(2, myFixture.file.names().count { it.name == "total" })
    }

    fun testRenameAcrossServiceFiles() {
        val layer =
            myFixture.addFileToProject(
                "clock.blood",
                "namespace shop\nlayer Local: Clock { fn now() -> u64 {1} }",
            )
        file("namespace shop\nservice Clock { fn no<caret>w() -> u64 }\nfn f(){ Clock.now() }")
        myFixture.renameElementAtCaret("readTime")
        assertTrue(layer.text, layer.text.contains("fn readTime()"))
        assertTrue(myFixture.file.text.contains("Clock.readTime()"))
    }

    fun testTraitMethodCall() {
        val f =
            file(
                "trait Price { fn cost(x: Self) -> u64 }\nstruct Item {}\nimpl Price for Item { fn cost(x: Item) -> u64 { 1 } }\nfn calculate(x: Item) { x.cost() }"
            )
        assertEquals(f.names().first { it.name == "cost" }, f.names().last().reference?.resolve())
    }

    fun testAmbiguousTraitMethod() {
        val f =
            file(
                "trait Price { fn cost(x: Self) }\ntrait Other { fn cost(x: Self) }\nstruct Item {}\nimpl Price for Item {}\nimpl Other for Item {}\nfn f(x: Item) { x.cost() }"
            )
        assertNull(f.names().last().reference?.resolve())
    }

    fun testProtectImplementationsAndCalls() {
        val f =
            file(
                "priv trait Price {}\npriv struct Item {}\nimpl Price for Item {}\npriv fn cost() {}\nfn use() { cost() }"
            )
        for (n in
            f.names().filter {
                it.kind in setOf("trait", "struct", "fn") && it.name != "use"
            }) assertNull(n.name, Structure.canDelete(n))
    }

    fun testExtractEffects() {
        val source =
            "fn read(n: u64) -> u64 needs { Clock } fails { Error } { n }\nfn run(n: u64) -> u64 needs { Clock } fails { Error } {\n    read(n)?\n}"
        val f = file(source)
        val range = TextRange.from(source.lastIndexOf("read"), 8)
        val edits = Transform.extract(f, range, "fetch", true, false)
        val result = applyEdits(source, edits)
        assertTrue(
            result,
            result.contains("priv fn fetch(n: u64) -> u64 needs { Clock } fails { Error }"),
        )
        assertTrue(result.endsWith("fetch(n)?\n}"))
        assertTrue(edits.any { it.requiresCompiler })
    }

    fun testExtractedCallCompiles() {
        val source =
            """
            namespace hello

            priv fn report(n: u64) -> u64 needs { std.sys.Stdio } fails { std.sys.IoError } {
                std.sys.Stdio.write_out("ok")?
                n
            }

            pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {
                let n = 42u64
                let answer = report(n)?
                assert answer == n
            }
            """
                .trimIndent()
        val f = file(source)
        val range = TextRange.from(source.indexOf("report(n)?"), "report(n)?".length)
        val edits = Transform.extract(f, range, "showValue", true, false)
        val result = applyEdits(source, edits)
        assertTrue(
            result,
            result.contains(
                "priv fn showValue(n: u64) -> u64 needs { std.sys.Stdio } fails { std.sys.IoError }"
            ),
        )
        assertTrue(result, result.contains("let answer = showValue(n)?"))
        val binary = detect()
        if (binary.isEmpty()) return
        val root = java.nio.file.Files.createTempDirectory("blood-extract").toFile()
        try {
            File("samples/hello/package.blood").copyTo(File(root, "package.blood"))
            for (output in
                listOf(result, applyEdits(source, f.extractionPlan(range, "showValue", true)))) {
                File(root, "main.blood").writeText(output)
                val process =
                    ProcessBuilder(binary, "check")
                        .directory(root)
                        .redirectErrorStream(true)
                        .start()
                if (!process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    fail("Blood check timed out")
                }
                assertEquals(
                    process.inputStream.bufferedReader().readText(),
                    0,
                    process.exitValue(),
                )
            }
        } finally {
            root.deleteRecursively()
        }
    }

    fun testUnsafeExtractionRefused() {
        for (call in listOf("report(n)", "report(move n)?", "report(mut n)?")) {
            val source = "fn report(n: u64) fails { Error } { }\nfn run(n: u64) {\n    $call\n}"
            val f = file(source)
            val range = TextRange.from(source.lastIndexOf(call), call.length)
            assertTrue(
                call,
                runCatching { Transform.extract(f, range, "fetch", true, false) }.exceptionOrNull()
                    is IllegalArgumentException,
            )
        }
    }

    fun testDiff() {
        fun message(body: String) =
            TestReport.messages(
                    """{"choices":[{"name":"demo","observation":{"stop":"Failed","detail":"blood failure: assert failed in demo\n$body\n"}}]}"""
                )[1]
        assertTrue(message("2 != 3").contains("actual='2' expected='3'"))
        assertFalse(message("a != b != c").contains("expected="))
    }

    fun testClassAndSymbolIndex() {
        myFixture.addFileToProject("catalog.blood", "struct Catalog {}\nfn findProduct(){}")
        val classes = Classes().getNames(project, false).toSet()
        val symbols = Symbols().getNames(project, false).toSet()
        assertTrue("Catalog" in classes)
        assertFalse("findProduct" in classes)
        assertTrue(symbols.containsAll(listOf("Catalog", "findProduct")))
        assertFalse(symbols.any { ':' in it })
        assertEquals(1, Classes().getItemsByName("Catalog", "Catalog", project, false).size)
    }

    fun testIndexAfterEdit() {
        val f = myFixture.addFileToProject("lib.blood", "fn original(){}")
        assertEquals(f, DeclarationIndex.named(project, "original").single().containingFile)
        val manager = PsiDocumentManager.getInstance(project)
        val doc = manager.getDocument(f)!!
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            doc.setText("fn replacement(){}")
            manager.commitDocument(doc)
        }
        assertTrue(DeclarationIndex.named(project, "original").isEmpty())
        assertEquals(f, DeclarationIndex.named(project, "replacement").single().containingFile)
    }

    fun testGeneratedWorkspaceIndex() {
        val setup =
            kotlin.system.measureTimeMillis {
                repeat(120) { i ->
                    myFixture.addFileToProject(
                        "src/module$i.blood",
                        (0 until 40).joinToString("\n") { "fn compute_${i}_$it() -> u64 { $it }" },
                    )
                }
                assertEquals(
                    "module119.blood",
                    DeclarationIndex.named(project, "compute_119_39").single().containingFile.name,
                )
            }
        val warm =
            kotlin.system.measureTimeMillis {
                repeat(100) { i ->
                    assertEquals(
                        "module$i.blood",
                        DeclarationIndex.named(project, "compute_${i}_7")
                            .single()
                            .containingFile
                            .name,
                    )
                }
            }
        println(
            "Blood benchmark 120 files, 4800 declarations, setup and first lookup ${setup}ms, 100 named lookups ${warm}ms"
        )
    }

    fun testCorpus() {
        val files = File("src/test/testData/blood").listFiles()!!.filter { it.extension == "blood" }
        assertEquals(15, files.size)
        assertTrue(File("src/test/testData/blood/LICENSE").readText().contains("Anomaly"))
        val errors = mutableListOf<String>()
        for (f in files) {
            val text = f.readText().replace("\r\n", "\n")
            val tree =
                PsiFileFactory.getInstance(project).createFileFromText(f.name, BloodFileType, text)
            assertEquals(f.name, text, tree.text)
            assertTrue(f.name, tree.names().isNotEmpty())
            for (e in
                PsiTreeUtil.findChildrenOfType(tree, PsiErrorElement::class.java).take(4)) errors +=
                f.name +
                    " " +
                    e.errorDescription +
                    " " +
                    text.substring(
                        (e.textOffset - 15).coerceAtLeast(0),
                        (e.textOffset + 18).coerceAtMost(text.length),
                    )
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }
}

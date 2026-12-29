package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class LanguageFeaturesTest : BasePlatformTestCase() {
    private fun file(source: String) = myFixture.configureByText("main.blood", source)

    fun testGenericFunction() {
        val f = file("fn identity<T: std.Copy>(x: T) -> T { x }")
        assertNull(PsiTreeUtil.findChildOfType(f, PsiErrorElement::class.java))
        val names = f.names().filter { it.name == "T" }
        assertEquals(3, names.size)
        assertEquals("type parameter", names.first().kind)
        assertTrue(names.drop(1).all { it.reference?.resolve() == names.first() })
        assertEquals("parameter", (f.names().last().reference?.resolve() as NameNode).kind)
    }

    fun testGenericStruct() {
        val f = file("struct Pair<T> { left: T, right: T }\nfn main(){ T }")
        val names = f.names().filter { it.name == "T" }
        assertEquals(names.first(), names[1].reference?.resolve())
        assertEquals(names.first(), names[2].reference?.resolve())
        assertNull(names.last().reference?.resolve())
    }

    fun testClosureBinding() {
        val f = file("fn f(x: u64){ xs.retain { x => x > 0 }\n assert x > 1 }")
        val names = f.names().filter { it.name == "x" }
        assertEquals("closure parameter", names[1].kind)
        assertEquals(names[1], names[2].reference?.resolve())
        assertEquals(names[0], names[3].reference?.resolve())
    }

    fun testPairClosure() {
        val f = file("fn f(){xs.fold { a, b => a + b }}")
        val names = f.names().filter { it.name == "b" }
        assertEquals(names.first(), names.last().reference?.resolve())
    }

    fun testIsBinding() {
        val f = file("fn f(){if option is .Some(v) { assert v > 0 }\nv}")
        val names = f.names().filter { it.name == "v" }
        assertEquals(names.first(), names[1].reference?.resolve())
        assertNull(names.last().reference?.resolve())
    }

    fun testComparisonIsNotGeneric() {
        val f = file("fn f(x: u64){if x < 3 && x > 1 { assert true }}")
        assertNull(PsiTreeUtil.findChildOfType(f, PsiErrorElement::class.java))
        assertTrue(f.names().none { it.kind == "type parameter" })
    }

    fun testRenameInterpolation() {
        file("fn greet(wh<caret>o: str) -> str { \"hello \$who \${who} \$\$who\" }")
        myFixture.renameElementAtCaret("person")
        assertEquals(
            "fn greet(person: str) -> str { \"hello \$person \${person} \$\$who\" }",
            myFixture.file.text,
        )
    }

    fun testCrossFileInline() {
        val caller = myFixture.addFileToProject("caller.blood", "fn f(){double(10)}")
        val f = file("priv fn double(x: i32) -> i32 { x + x }")
        val changes = Transform.inlineChanges(f.names().first())
        assertEquals("", applyEdits(f.text, changes.getValue(f)))
        assertEquals("fn f(){(10 + 10)}", applyEdits(caller.text, changes.getValue(caller)))
    }

    fun testIntroduceParameterAcrossFiles() {
        val caller = myFixture.addFileToProject("caller.blood", "fn f(){scale(4)}")
        val f = file("priv fn scale(x: u64) -> u64 { x * 5 }")
        val changes =
            Transform.parameterChanges(f, TextRange.from(f.text.indexOf("5"), 1), "factor")
        assertTrue(applyEdits(f.text, changes.getValue(f)).contains("factor: u64"))
        assertEquals("fn f(){scale(4, 5)}", applyEdits(caller.text, changes.getValue(caller)))
    }

    fun testTypedLocalCapture() {
        val f = file("fn total(price: i64) -> i64 {\n    let qty: i64 = 2\n    price * qty\n}")
        val range = TextRange.from(f.text.indexOf("price *"), 11)
        val result = applyEdits(f.text, Transform.extract(f, range, "multiply", true, false))
        assertTrue(result, result.contains("multiply(price: i64, qty: i64) -> i64"))
    }

    fun testWizardTemplatesCompile() {
        val binary = detect()
        for (kind in ProjectKind.entries) {
            val root = Files.createTempDirectory("blood wizard ")
            try {
                kind.create(root, "catalog")
                assertTrue(Files.isRegularFile(root.resolve(kind.entry)))
                if (kind == ProjectKind.UI || kind == ProjectKind.HTTP) {
                    val sample = Files.readString(root.resolve(kind.entry))
                    if (kind == ProjectKind.UI)
                        assertEquals("Model", uiTargets(sample).single().model)
                    else assertEquals("/status", routes(sample).single().path)
                    assertTrue(
                        Files.readString(root.resolve("package.blood")).contains("source: .Blood")
                    )
                } else if (binary.isNotEmpty() && kind != ProjectKind.WORKSPACE) {
                    val process =
                        ProcessBuilder(binary, "test")
                            .directory(root.toFile())
                            .redirectErrorStream(true)
                            .start()
                    if (!process.waitFor(60, TimeUnit.SECONDS)) {
                        process.destroyForcibly()
                        fail("Compiler timed out")
                    }
                    assertEquals(
                        process.inputStream.bufferedReader().readText(),
                        0,
                        process.exitValue(),
                    )
                }
            } finally {
                root.toFile().deleteRecursively()
            }
        }
    }

    fun testWizardRefusesOverwrite() {
        val root = Files.createTempDirectory("blood project ")
        try {
            Files.writeString(root.resolve("main.blood"), "original")
            assertTrue(runCatching { ProjectKind.EXECUTABLE.create(root, "catalog") }.isFailure)
            assertEquals("original", Files.readString(root.resolve("main.blood")))
            assertFalse(Files.exists(root.resolve("package.blood")))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    fun testWizardRejectsInvalidNames() {
        for (name in listOf("fn", "../../app", "with spaces", "test")) assertTrue(
            runCatching { ProjectKind.LIBRARY.files(name) }.isFailure
        )
    }
}

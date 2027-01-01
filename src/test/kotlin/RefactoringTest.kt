package dev.jetplugins.blood

import com.intellij.openapi.util.TextRange
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Files

class RefactoringTest : BasePlatformTestCase() {
    fun testValidationUsesRealWorkspaceBoundaries() {
        val root = Files.createTempDirectory("blood project ")
        try {
            val project = Files.createDirectory(root.resolve("app"))
            val pkg = Files.createDirectory(project.resolve("pkg"))
            val sibling = Files.createDirectory(root.resolve("app-other"))
            val alias = pkg.resolve("..")
            assertTrue(containsWorkspace(alias, project))
            assertTrue(containsWorkspace(alias, pkg))
            assertFalse(containsWorkspace(alias, sibling))
            assertFalse(containsWorkspace(project, project.resolve("../app-other")))
            if (!com.intellij.openapi.util.SystemInfo.isWindows) {
                val link = Files.createSymbolicLink(project.resolve("outside"), sibling)
                assertFalse(containsWorkspace(project, link))
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun file(source: String) = myFixture.configureByText("test.blood", source) as BloodFile

    private val source = "namespace math\nfn twice(x: u64) -> u64 {\n    x + x\n}"
    private val range = TextRange.from(source.indexOf("x +"), 5)

    fun testVariable() {
        val result = applyEdits(source, Transform.extract(file(source), range, "sum", false, false))
        assertEquals(source.replace("x + x", "let sum = x + x\n    sum"), result)
    }

    fun testFunction() {
        val result = applyEdits(source, Transform.extract(file(source), range, "sum", true, false))
        assertTrue(result.contains("priv fn sum(x: u64) -> u64"))
        assertTrue(result.endsWith("    sum(x)\n}"))
    }

    fun testExtractConflict() {
        val f = file(source)
        assertTrue(runCatching { Transform.extract(f, range, "twice", false, false) }.isFailure)
    }

    fun testNoKeywords() {
        assertFalse(BloodNames().isIdentifier("fn", project))
    }

    fun testConstant() {
        val s = "fn f() -> u64 {\n    42\n}"
        val result =
            applyEdits(
                s,
                Transform.extract(
                    file(s),
                    TextRange.from(s.indexOf("42"), 2),
                    "LIMIT",
                    false,
                    true,
                ),
            )
        assertTrue(result.startsWith("priv const LIMIT: u64 = 42"))
    }

    fun testInline() {
        val s = "fn f() {\n    let n = 12\n    assert n == 12\n}"
        val decl = file(s).names().first { it.name == "n" }
        assertEquals("fn f() {\n    assert 12 == 12\n}", applyEdits(s, Transform.inline(decl)))
    }

    fun testMutatedBinding() {
        val decl = file("fn f() {\n let n = 2\n n += 3\n}").names().first { it.name == "n" }
        assertTrue(runCatching { Transform.inline(decl) }.isFailure)
        assertNull(deletableRange(decl))
    }

    fun testSafeDelete() {
        val s = "fn f() {\n    let n = 3\n}"
        val decl = file(s).names().first { it.name == "n" }
        assertEquals("fn f() {\n}", applyEdits(s, listOf(Edit(deletableRange(decl)!!, ""))))
    }

    fun testSignature() {
        val s = "priv fn sub(a: u64, b: u64) -> u64 { a - b }\nfn main(){ sub(3, 2) }"
        val decl = file(s).names().first()
        assertEquals(
            s.replace("a: u64, b: u64", "b: u64, a: u64").replace("3, 2", "2, 3"),
            applyEdits(s, Transform.signature(decl, listOf("b", "a"))),
        )
    }

    fun testNoEffectReordering() {
        val decl = file("priv fn f(a: u64, b: u64) {}\nfn main(){ f(g(), 1) }").names().first()
        assertTrue(runCatching { Transform.signature(decl, listOf("b", "a")) }.isFailure)
    }

    fun testOverlap() {
        assertTrue(
            runCatching {
                applyEdits("test", listOf(Edit(TextRange(0, 2), ""), Edit(TextRange(1, 3), "")))
            }
                .isFailure
        )
    }

    fun testLibraryIndex() {
        val home = Files.createTempDirectory("blood space").toFile()
        try {
            val dir = home.resolve("share/skill")
            dir.mkdirs()
            dir.resolve("std.sig")
                .writeText(
                    "fn std.sys.Stdio.write_out(bytes: [u8])\nfn std.sys.Stdio.write_err(bytes: [u8])\n" +
                        "shareable extern service std.sys.Stdio\nlinear struct std.sys.Handle\n" +
                        "layer std.sys.SystemStdio: std.sys.Stdio"
                )
            val lib = Libraries()
            val path = home.resolve("blood").path
            assertEquals(
                listOf("write_out", "write_err"),
                lib.members(path, "std.sys.Stdio").map { it.name },
            )
            assertEquals("sys", lib.members(path, "std").single().name)
            assertEquals(
                listOf("Stdio", "Handle", "SystemStdio"),
                lib.members(path, "std.sys").filter { it.source != null }.map { it.name },
            )
        } finally {
            home.deleteRecursively()
        }
    }

    fun testInspection() {
        myFixture.enableInspections(DeclarationInspection())
        file("fn f(x: u64, x: u64) {}")
        assertTrue(myFixture.doHighlighting().any { it.description == "Duplicate parameter 'x'" })
    }

    fun testQuickFix() {
        myFixture.enableInspections(SimplifyInspection())
        file("fn f(){ if (<caret>true) {} }")
        myFixture.launchAction(myFixture.findSingleIntention("Remove unnecessary parentheses"))
        assertTrue(myFixture.file.text.contains("if true"))
    }

    fun testInlineFunction() {
        val s = "priv fn twice(x: u64) -> u64 { x + x }\nfn main(){ twice(6) }"
        val fn = file(s).names().first()
        assertEquals("fn main(){ (6 + 6) }", applyEdits(s, Transform.inlineFunction(fn)).trim())
    }

    fun testIntroduceParameter() {
        val s = "priv fn plus(x: u64) -> u64 { x + 1 }\nfn main(){ plus(6) }"
        val edits =
            Transform.introduceParameter(file(s), TextRange.from(s.indexOf("1"), 1), "delta")
        assertEquals(
            "priv fn plus(x: u64, delta: u64) -> u64 { x + delta }\nfn main(){ plus(6, 1) }",
            applyEdits(s, edits),
        )
    }

    fun testRefuseEffectfulArguments() {
        val fn =
            file("priv fn twice(x: u64) -> u64 { x + x }\nfn main(){ twice(next()) }")
                .names()
                .first()
        assertTrue(runCatching { Transform.inlineFunction(fn) }.isFailure)
    }
}

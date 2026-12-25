package dev.jetplugins.blood

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import junit.framework.TestCase

class ToolchainTest : TestCase() {
    fun testFindingsAreScopedToSource() {
        val report =
            """{"findings":[{"rule":"unused_local","severity":"warning","span":{"file":"main.blood","line":8,"col":5},"message":"unused variable"}]}"""
        val base = File("samples/hello")
        assertTrue(Lint.parse(report, base, base.resolve("package.blood")).isEmpty())
        assertEquals(
            Finding(8, 5, "unused_local", "unused variable", true),
            Lint.parse(report, base, base.resolve("main.blood")).single(),
        )
    }

    fun testNoCompilerErrorDuplicates() {
        assertTrue(
            Lint.parse("""{"diagnostics":["check failed"]}""", File("."), File("main.blood"))
                .isEmpty()
        )
    }

    fun testRealToolsWhenInstalled() {
        val binary = detect()
        if (binary.isBlank()) {
            assertFalse("CI requires the pinned Blood compiler", System.getenv("CI") == "true")
            return
        }
        val root = Files.createTempDirectory("blood verification ").toFile()
        try {
            File("samples/hello").copyRecursively(root)
            val source = root.resolve("main.blood")
            source.writeText(
                source
                    .readText()
                    .replace(
                        "    std.sys.Stdio.write_out",
                        "    let unused = 42u64\n    std.sys.Stdio.write_out",
                    )
            )
            fun execute(command: String): String {
                val result = root.resolve("report.json")
                val proc =
                    ProcessBuilder(binary, "--json", command)
                        .directory(root)
                        .redirectOutput(result)
                        .redirectError(ProcessBuilder.Redirect.INHERIT)
                        .start()
                if (!proc.waitFor(90, TimeUnit.SECONDS)) {
                    proc.destroyForcibly()
                    fail("$command timed out")
                }
                assertTrue(result.readText(), result.length() > 0)
                return result.readText()
            }
            assertTrue(
                Lint.parse(execute("lint"), root, source).any {
                    it.rule == "unused_local" && it.line == 8
                }
            )
            val passed = TestReport.messages(execute("test"))
            assertTrue(
                passed.toString(),
                passed.any { it.contains("hello.greets") } &&
                    passed.none { it.contains("testFailed") },
            )
            source.writeText(source.readText().replace("assert greet() ==", "assert greet() !="))
            assertTrue(TestReport.messages(execute("test")).any { it.contains("testFailed") })
        } finally {
            root.deleteRecursively()
        }
    }
}

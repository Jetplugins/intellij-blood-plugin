package dev.jetplugins.blood

import java.nio.file.Files
import junit.framework.TestCase

class ExamplesTest : TestCase() {
    fun testExamples() {
        assertEquals(6, examples.size)
        for ((name, source) in examples) {
            assertTrue(name, source.startsWith("namespace scratch") && source.contains("test \""))
            val compiler = System.getenv("BLOOD_EXAMPLE_COMPILER") ?: continue
            val root = Files.createTempDirectory("blood-example").toFile()
            try {
                root.resolve("scratch.blood").writeText(source)
                root
                    .resolve("package.blood")
                    .writeText("Package { name: \"scratch\", version: \"0.1.0\" }\n")
                val process =
                    ProcessBuilder(compiler, "test")
                        .directory(root)
                        .redirectErrorStream(true)
                        .start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(name + "\n" + output, 0, process.waitFor())
            } finally {
                root.deleteRecursively()
            }
        }
    }
}

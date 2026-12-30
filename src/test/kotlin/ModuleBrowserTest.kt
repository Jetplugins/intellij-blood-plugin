package dev.jetplugins.blood

import java.nio.file.Files
import junit.framework.TestCase

class ModuleBrowserTest : TestCase() {
    fun testModule() {
        val root = Files.createTempDirectory("module-test").toFile()
        val module = root.resolve("add.wasm")
        module.writeBytes(byteArrayOf(0, 97, 115, 109, 1, 0, 0, 0))
        val data = moduleResources(root, module)
        assertTrue("runner.js" in data)
        assertTrue(runCatching { moduleResources(root.resolve("nested"), module) }.isFailure)
        module.writeText("not a wasm file")
        assertTrue(runCatching { moduleResources(root, module) }.isFailure)
        module.delete()
        root.delete()
    }
}

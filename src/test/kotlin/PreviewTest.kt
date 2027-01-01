package dev.jetplugins.blood

import java.io.File
import junit.framework.TestCase

class PreviewTest : TestCase() {
    private val source = File("samples/ui/preferences.blood").readText()

    fun testSupportedReleases() {
        assertEquals(release, PreviewBuild.versions.first())
        assertTrue(
            PreviewBuild.versions.containsAll(
                listOf("0.0.23", "0.0.26", "0.0.27", "0.0.28", "0.0.29", "0.0.30")
            )
        )
    }

    fun testTargets() {
        val t = uiTargets(source).single()
        assertEquals("draw", source.substring(t.offset, t.offset + 4))
        assertEquals("Msg", t.msg)
        assertTrue(uiTargets("/// impl ui.App<M> for App\nfn draw() {}").isEmpty())
        assertTrue(uiTargets("fn draw() { let a = \"impl ui.App<M> for App\" }").isEmpty())
        assertTrue(
            uiTargets(source.replace("fn on(", "fn on_bad(").replace("move cmds", "bogus"))
                .isEmpty()
        )
        val app = uiTargets("impl ui.App<Event> for Counter {}").single()
        assertTrue(app.app)
        assertEquals("Counter", app.model)
        assertEquals("Event", app.msg)
    }

    fun testDesktop() {
        val app =
            source +
                "\npub fn main() -> u8 { provide { ui.WindowHost } { ui.app.run(\"Prefs\",320.0,200.0,Model {},draw,on) } }"
        assertTrue(uiTargets(app).single().native)
        assertFalse(previewSource(app).contains("fn main"))
        assertTrue(previewSource(app).contains("fn draw"))
    }

    fun testCatalogUsesProjectRelativePathsThroughAliases() {
        val project = java.nio.file.Files.createTempDirectory("blood ui ").toFile()
        try {
            val root = project.resolve("app").apply { mkdirs() }
            val file = root.resolve("views/checklist.blood")
            file.parentFile.mkdirs()
            file.createNewFile()
            val catalog =
                """version = 1
                [[preview]]
                name = "Checklist"
                file = "views/checklist.blood"
            """
            val alias =
                if (com.intellij.openapi.util.SystemInfo.isWindows) root.resolve("views/..")
                else
                    java.nio.file.Files.createSymbolicLink(
                            project.resolve("alias").toPath(),
                            root.toPath(),
                        )
                        .toFile()
            for (base in listOf(root, alias)) {
                val path = relativeUiPath(base, file)
                assertEquals("Checklist", uiVariants(catalog, path, "Model").single().name)
            }
            assertEquals("../other.blood", relativeUiPath(root, project.resolve("other.blood")))
        } finally {
            project.deleteRecursively()
        }
    }

    fun testVariants() {
        val catalog = File("samples/ui/blood-pro-ui.toml").readText()
        val variants = uiVariants(catalog, "preferences.blood", "Model")
        assertEquals(2, variants.size)
        assertEquals(390 to 844, viewport(variants.last().size))
        assertNull(viewport(variants.first().size))
        assertTrue(uiVariants(catalog, "another.blood", "Model").isEmpty())
        assertTrue(runCatching { viewport("4097x100") }.isFailure)
        assertTrue(runCatching { uiVariants("version = 2", "a", "b") }.isFailure)
    }

    fun testHost() {
        PreviewHost(mapOf("test.js" to "const x=1".toByteArray()), null).use { host ->
            val uri = java.net.URI(host.url)
            assertTrue(uri.toURL().readText().contains("host.js"))
            assertEquals("const x=1", uri.resolve("test.js").toURL().readText())
            for (file in listOf("view.blood", "../test.js", "%2E%2E/test.js")) {
                assertTrue(runCatching { uri.resolve(file).toURL().readText() }.isFailure)
            }
        }
    }

    fun testSamples() {
        if (System.getenv("BLOOD_UI_ARCHIVES") == null) return
        val errors = mutableListOf<String>()
        for (name in listOf("checklist", "counter", "form")) {
            val text = File("samples/ui/$name.blood").readText()
            val target = uiTargets(text).single()
            try {
                PreviewBuild.build(detect(), "", text, target, "", false) {}
            } catch (e: Exception) {
                errors += "$name: ${e.message}"
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    fun testRealWasm() {
        if (System.getenv("BLOOD_UI_ARCHIVES") == null) return
        for (bin in
            listOfNotNull(
                    System.getenv("BLOOD_EXAMPLE_COMPILER") ?: detect(),
                    System.getenv("BLOOD_UI_29"),
                    System.getenv("BLOOD_UI_28"),
                    System.getenv("BLOOD_UI_27"),
                    System.getenv("BLOOD_UI_26"),
                    System.getenv("BLOOD_UI_23"),
                )
                .distinct()) {
            val target = uiTargets(source).single()
            val files = PreviewBuild.build(bin, "", source, target, "", false) {}
            assertEquals(listOf<Byte>(0, 97, 115, 109), files.getValue("surface.wasm").take(4))
            assertTrue(files.containsKey("host.js"))
            val cached = PreviewBuild.build(bin, "", source, target, "", true) {}
            assertTrue(
                cached.getValue("surface.wasm").contentEquals(files.getValue("surface.wasm"))
            )
        }
    }
}

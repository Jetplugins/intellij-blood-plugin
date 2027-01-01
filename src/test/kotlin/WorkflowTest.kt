package dev.jetplugins.blood

import com.google.gson.*
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import junit.framework.TestCase

class WorkflowTest : TestCase() {
    private fun parse(raw: String) = JsonParser.parseString(raw).asJsonObject

    fun testPropertyCases() {
        val raw =
            """{"choices":[{"name":"a","observation":{"stop":"Failed","original":"bt1_a_15","reduced":"bt1_a_1","probes":5,"seed":0,"history":[{"kind":"Cancel","step":9}]}},{"name":"b","observation":null}]}"""
        val data = parse(raw)
        val r = repros(data, "root").single()
        assertEquals("bt1_a_1", r.reduced)
        assertEquals("bt1_a_15", r.original)
        assertTrue(TestReport.messages(raw).any { it.contains(r.reduced) })
        assertTrue(scheduleEvents(data).single().contains("Cancellation"))
        assertTrue(formatTrace(data).contains("Cancel"))
    }

    fun testMigrations() {
        val diff = "--- a\n+++ a\n@@ -1,2 +1,2 @@\n-A\n+B\n X\n@@ -4,1 +4,2 @@\n Z\n+tail\n"
        assertEquals("B\nX\nY\nZ\ntail\n", patchBlood("A\nX\nY\nZ\n", diff))
        assertTrue(runCatching { patchBlood("changed\nX\nY\nZ\n", diff) }.isFailure)
        assertTrue(runCatching { patchBlood("", "") }.isFailure)
    }

    fun testHttp() {
        val code =
            """
// @http.get(path: "/bad") fn bad()
@http.post(path: "/items/{id}", status: 201)
@http.body(value)
fn add(id: u64, value: str)
"""
        val r = routes(code).single()
        assertEquals("POST /items/{}", r.identity)
        assertEquals("id: u64, value: str", code.substring(r.args))
        assertTrue(r.request().contains("{{id}}"))
        assertEquals("/items/{id}", code.substring(r.pathStart, r.pathStart + r.path.length))
    }

    fun testCapabilities() {
        val http = ProjectKind.HTTP.files("sample").getValue("package.blood")
        assertEquals(4, capabilityEdges(http).size)
        assertTrue(capabilityEdges(http).any { it.contains("Net") })
        assertTrue(
            capabilityEdges(ProjectKind.UI.files("sample").getValue("package.blood"))
                .single()
                .contains("FFI")
        )
    }

    fun testProof() {
        for (status in listOf("BOUNDED", "PROVED", "UNKNOWN", "SAMPLED", "FAIL")) {
            val report = "$status case\n  0. [*] --> ready\n  1. ready -- run --> done"
            assertEquals("$status case", proofSummary(report))
            assertEquals(2, proofSteps(report).size)
        }
        assertNull(proofSummary("no verdict"))
    }

    fun testOwnership() {
        val sites =
            conflictLocations(
                "[access] rejected live_view at src/a.blood:5:16 (expr 7)\n at src/a.blood:2:5 (expr 4): borrowed here"
            )
        assertEquals(listOf(5, 2), sites.map { it.line })
        assertEquals("borrowed here", sites.last().reason)
    }

    fun testEffects() {
        val before = "save() fails { Error } "
        val after = changeEffect(before, "needs", listOf("std.sys.Fs"), false)
        assertEquals("save() needs { std.sys.Fs } fails { Error } ", after)
        assertEquals(after, changeEffect(after, "needs", listOf("std.sys.Fs"), false))
        assertFalse("needs" in changeEffect(after, "needs", listOf("std.sys.Fs"), true))
        assertTrue(
            runCatching {
                changeEffect("go() needs { A /* comment */ } ", "needs", listOf("B"), false)
            }
                .isFailure
        )
    }

    fun testBenchmarks() {
        val sample = parse("""{"target":"a","rows":[{"name":"bench","median_ns":50}]}""")
        val old = parse("""{"target":"a","rows":[{"name":"bench","median_ns":40}]}""")
        assertEquals("25.00%", benchRows(sample, old).single()[3])
        old.addProperty("target", "b")
        assertEquals("—", benchRows(sample, old).single()[3])
    }

    fun testPixels() {
        val image = BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB)
        val copy = BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB)
        assertEquals(0, pixelChanges(image, copy).first)
        image.setRGB(2, 1, 0x123456)
        assertEquals(1, pixelChanges(image, copy).first)
        assertTrue(runCatching { pixelChanges(image, copy.getSubimage(0, 0, 1, 1)) }.isFailure)
    }

    fun testPreviewHelpers() {
        val dir = Files.createTempDirectory("component").toFile()
        try {
            val source = dir.resolve("main.blood")
            val helper = dir.resolve("model.blood")
            helper.writeText("namespace app\nstruct State {}")
            assertTrue(
                helpers(source, "namespace app", listOf(helper.name))
                    .values
                    .single()
                    .contains("namespace preview")
            )
            assertTrue(
                runCatching { helpers(source, "namespace app", listOf("../model.blood")) }.isFailure
            )
            assertTrue(
                runCatching { helpers(source, "namespace other", listOf(helper.name)) }.isFailure
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    fun testSnippets() {
        assertEquals(
            "self > 0",
            constraints("// type X = y where ignored\ntype Y = u64 where self > 0").getValue("Y"),
        )
        assertTrue(enumMatch("Mode", "A, B(u64)", "m").contains("Mode.B(_)"))
        assertTrue(serviceLayer("Ping", "fn ping() -> str", "Live").contains("fn ping() -> str"))
        assertEquals("assert true\n", docSamples("/// ```blood\n/// assert true\n/// ```").single())
        assertTrue(scriptMain("2u64").contains("${'$'}{result}"))
        assertNull(uiChannels("ui.Color { r: -1.0, g: 0.0, b: 0.0, a: 1.0 }"))
    }

    fun testPreviewStarterAndCompanion() {
        val compiler =
            System.getenv("BLOOD_EXAMPLE_COMPILER") ?: System.getenv("BLOOD_UI_26") ?: return
        if (System.getenv("BLOOD_UI_ARCHIVES") == null) return
        val program = ProjectKind.UI.files("sample").getValue("main.blood")
        val line = program.lines().first { "struct Model" in it }
        val view = program.replace(line, "")
        val model = previewSource("namespace sample\n$line")
        val files =
            PreviewBuild.build(
                compiler,
                "",
                view,
                uiTargets(view).single(),
                "",
                false,
                mapOf("model.blood" to model),
            ) {}
        assertEquals(listOf<Byte>(0, 97, 115, 109), files.getValue("surface.wasm").take(4))
    }

    fun testThemeSource() {
        val input = "// ui.Theme.dark()\nlet palette = ui.Theme.dark()"
        assertEquals("// ui.Theme.dark()\nlet palette = ui.Theme.light()", themeSource(input, true))
        assertEquals(input, themeSource(input, false))
    }

    fun testProfileCommands() {
        val entry =
            profileEntry(
                "// entry: \"fake.main\"\n" +
                    ProjectKind.CLI.files("demo").getValue("package.blood")
            )
        assertEquals("demo.main", entry)
        assertEquals(
            listOf("profile", "demo.main", "--sample", "--lines"),
            profileArgs(entry, "--lines"),
        )
        assertEquals(
            listOf("profile", "demo.main", "--asm", "--fn", "main", "--limit", "10"),
            profileArgs(entry, "--asm", "main"),
        )
    }

    fun testLiveTools() {
        val compilers =
            listOfNotNull(
                    System.getenv("BLOOD_EXAMPLE_COMPILER") ?: detect().takeIf { it.isNotBlank() },
                    System.getenv("BLOOD_UI_29"),
                    System.getenv("BLOOD_UI_28"),
                    System.getenv("BLOOD_UI_27"),
                    System.getenv("BLOOD_UI_26"),
                )
                .distinct()
        for (bin in compilers) {
            val dir = Files.createTempDirectory("blood-tools").toFile()
            try {
                ProjectKind.VERIFY.create(dir.toPath(), "sample")
                dir.resolve("checks.blood")
                    .appendText(
                        "\n@derive(std.Json)\npub struct Entry { pub label: str }\n\ntest \"bound of values\" (seed: u64, mut t: std.Tape) { let n = t.pick(100); assert n < 2 }\n"
                    )
                fun command(vararg args: String, expected: Int = 0): JsonObject {
                    val log = dir.resolve("out.json")
                    val process =
                        ProcessBuilder(listOf(bin, "--json") + args)
                            .directory(dir)
                            .redirectOutput(log)
                            .redirectError(dir.resolve("error.txt"))
                            .apply { environment()["BLOOD_OFFLINE"] = "1" }
                            .start()
                    if (!process.waitFor(60, TimeUnit.SECONDS)) {
                        process.destroyForcibly()
                        fail("Timed out")
                    }
                    assertEquals(log.readText().take(400), expected, process.exitValue())
                    return parse(log.readText())
                }
                val failures = command("test", "--engine", "vm", "-k", "bound", expected = 1)
                val replay = repros(failures, dir.path).single()
                assertTrue(replay.reduced.contains("bound of values"))
                val params = listOf("--replay", replay.reduced)
                assertEquals(
                    params,
                    com.intellij.util.execution.ParametersListUtil.parse(
                        com.intellij.util.execution.ParametersListUtil.join(params)
                    ),
                )
                assertTrue(replay.reduced.startsWith("bt1_"))
                val trace = command("test", "--trace", "--replay", replay.reduced, expected = 1)
                assertTrue(scheduleEvents(trace).isNotEmpty())
                assertTrue(
                    expanded(command("show", "--expanded", "sample.Entry")).contains("from_json")
                )
                val version =
                    ProcessBuilder(bin, "version")
                        .directory(dir)
                        .start()
                        .inputStream
                        .bufferedReader()
                        .readText()
                        .trim()
                        .split(" ")
                        .getOrNull(1)
                val previous =
                    when (version) {
                        "0.0.30" -> "0.0.29"
                        "0.0.29" -> "0.0.28"
                        "0.0.28" -> "0.0.27"
                        "0.0.27" -> "0.0.26"
                        "0.0.26" -> "0.0.23"
                        else -> continue
                    }
                val packages = packageList(command("pkg", "search")).values.map { it.field("name") }
                assertTrue("verify" in packages)
                if (version != "0.0.26") {
                    assertTrue(packages.size >= 128)
                    assertTrue("mcp.client" in packages)
                }
                if (version in listOf("0.0.29", "0.0.30")) {
                    assertTrue(packages.containsAll(listOf("bibtex", "epub", "s3.sigv4")))
                }
                if (version in listOf("0.0.28", "0.0.29", "0.0.30")) {
                    assertTrue(
                        packages.containsAll(listOf("crypto.awslc", "tls.awslc", "motion", "otel"))
                    )
                    assertFalse("crypto.openssl" in packages || "tls.openssl" in packages)
                }
                val windows = com.intellij.openapi.util.SystemInfo.isWindows
                val rewrite =
                    command(
                        "rewrite",
                        "--from",
                        previous,
                        "--to",
                        version,
                        expected = if (windows) 2 else 0,
                    )
                if (windows) {
                    assertEquals("usage", rewrite.field("error"))
                    assertTrue(rewrite.field("message").contains("requires Linux or macOS"))
                    assertEquals(0, rewrite.getAsJsonArray("committed").size())
                } else assertEquals("false", rewrite.field("applied"))
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    fun testBorrowedSlotLocations() {
        val sites =
            conflictLocations(
                "[access] rejected live_view: cannot mutate or move `cur` while view `slice` borrows it (borrowed at expr 5) — finish using `slice` first (demo:demo.read) at src/my file.blood:6:5 (expr 8)\n" +
                    " --> src/my file.blood:6:5\n at src/my file.blood:5:17 (expr 5): `slice` borrows `cur` here"
            )
        assertEquals(listOf("src/my file.blood", "src/my file.blood"), sites.map { it.path })
        assertEquals(listOf(6 to 5, 5 to 17), sites.map { it.line to it.column })
        assertEquals("`slice` borrows `cur` here", sites.last().reason)
        val escape =
            conflictLocations(
                "[access] rejected view_escapes: borrowed view (borrowed at expr 4) (demo:demo.escape) at src/a.blood:5:5 (expr 4)"
            )
        assertEquals("src/a.blood", escape.single().path)
    }
}

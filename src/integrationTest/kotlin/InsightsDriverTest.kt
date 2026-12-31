import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.*
import com.intellij.driver.sdk.ui.*
import com.intellij.driver.sdk.ui.components.common.codeEditorForFile
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.*
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.remote.Window
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.models.*
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.LocalProjectInfo
import com.intellij.ide.starter.runner.Starter
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import java.nio.file.*
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

class InsightsDriverTest {
    @Test
    fun inspectOwnership() {
        val root = Files.createTempDirectory("blood-ui").resolve("hello")
        Path.of("samples/hello").toFile().copyRecursively(root.toFile())
        Files.write(
            root.resolve("app.wasm"),
            java.util.HexFormat.of()
                .parseHex(
                    "0061736d0100000001070160027f7f017f030201000503010001071002036164640000066d656d6f727902000a09010700200020016a0b"
                ),
        )
        Files.writeString(
            root.resolve("bench.txt"),
            """{"target":"aarch64-apple-darwin","rows":[{"name":"search.bench_rank_candidates_by_relevance_and_publication_date","median_ns":431},{"name":"search.bench_index","median_ns":240},{"name":"search.bench_parse","median_ns":125}]}
{"target":"aarch64-apple-darwin","rows":[{"name":"search.bench_rank_candidates_by_relevance_and_publication_date","median_ns":520,"p95_ns":568,"allocs":4,"buffer_copies":0,"insts":1054},{"name":"search.bench_index","median_ns":198,"p95_ns":233},{"name":"search.bench_parse","median_ns":125,"p95_ns":137},{"name":"search.bench_merge","median_ns":14.5,"p95_ns":19}]}""",
        )
        Files.writeString(
            root.resolve("timeline.txt"),
            """{"choices":[{"observation":{"history":[
            {"step":1,"kind":"Fork","symbol":"catalog.search","task":"Primary","time_ns":0},
            {"step":2,"kind":"Fork","symbol":"mirror.search","task":"Mirror","time_ns":18},
            {"step":3,"kind":"Winner","symbol":"mirror.search","task":"Mirror","time_ns":364},
            {"step":4,"kind":"Cancel","symbol":"catalog.search","task":"Primary","time_ns":366},
            {"step":5,"kind":"Cleanup","symbol":"catalog.close","task":"Primary","time_ns":387}
        ]}}]}""",
        )
        val main = root.resolve("main.blood")
        Files.writeString(
            main,
            """namespace hello

fn longer(x: str, y: str) -> view str {
    if x.len() > y.len() { x } else { y }
}

pub fn main() {
    let constellation = "Andromeda"
    let label = longer(constellation, "Orion")
    let _ = move constellation
    assert label.len() == 9
}
""",
        )
        Files.writeString(
            root.resolve("witness.txt"),
            """FAIL airlock · Both doors must never open together
0. [*] --> Sealed
1. Sealed -- Check pressure --> Ready
2. Ready -- Enter --> Inner door open
3. Inner door open -- Override --> Both doors open while maintenance override is active
""",
        )
        Files.createDirectories(root.resolve(".idea"))
        Files.writeString(
            root.resolve(".idea/workspace.xml"),
            """<project version="4"><component name="BloodSettings"><option name="server" value="false"/></component></project>""",
        )
        Starter.newContext(
                "bloodInsights",
                TestCase(
                    IdeInfo.IdeaUltimate.copy(version = "2025.2", buildNumber = ""),
                    LocalProjectInfo(root),
                ),
            )
            .apply {
                for (id in listOf("plugin", "lsp4ij")) PluginConfigurator(this)
                    .installPluginFromPath(Path.of(System.getProperty("blood.test.$id.path")))
                PluginConfigurator(this)
                    .disablePlugins(
                        "com.intellij.kubernetes",
                        "com.intellij.javaee.app.servers.integration",
                        "org.jetbrains.completion.full.line",
                        "com.intellij.ml.llm",
                    )
                applyVMOptionsPatch {
                    addSystemProperty("ide.show.tips.on.startup.default.value", false)
                }
            }
            .runIdeWithDriver()
            .useDriverAndCloseIde {
                waitForProjectOpen(120.seconds)
                openFile("main.blood", singleProject(), waitForCodeAnalysis = true)
                fun capture(
                    name: String,
                    target: com.intellij.driver.sdk.ui.remote.Component,
                ) {
                    Thread.sleep(1300)
                    if (System.getenv("BLOOD_SCREENSHOTS") == "true") {
                        val title =
                            if (name.startsWith("ownership")) "Ownership of constellation"
                            else "Verification Explorer"
                        check(withContext(OnDispatcher.EDT) { target.getBounds() }.width > 0)
                        captureDialog(name, title)
                    } else if (System.getenv("CI") == "true") takeScreenshot(name)
                }
                ideFrame {
                    val editor = codeEditorForFile("main.blood")
                    editor.setFocus()
                    waitFor("Sample is loaded", 30.seconds) { editor.text.contains("pub fn main") }
                    val frame = driver.cast(component, Window::class)
                    waitFor("Indexing completed", 120.seconds) {
                        !driver.service(BloodDumb::class, requireNotNull(project)).isDumb()
                    }
                    driver.withContext(OnDispatcher.EDT) {
                        frame.setBounds(60, 55, 1080, 680)
                        frame.toFront()
                        driver.cast(editor.editor, BloodEditor::class).setFontSize(18)
                    }
                    driver.invokeAction("HideAllWindows", now = false, component = editor.component)
                    Thread.sleep(11500)
                    driver.withContext(OnDispatcher.EDT) { frame.toFront() }
                    editor.setFocus()
                    waitFor("Indexing finished", 120.seconds) {
                        !driver.service(BloodDumb::class, requireNotNull(project)).isDumb()
                    }
                    editor.moveCaretToOffset(editor.text.indexOf("constellation") + 2)
                    driver.invokeAction("Blood.Borrow", now = false, component = editor.component)
                    ui.dialog(title = "Ownership of constellation") {
                        button("Go to Source").shouldBe(present)
                        val dialog = driver.cast(component, Window::class)
                        capture("ownership", dialog)
                        driver.withContext(OnDispatcher.EDT) {
                            dialog.setBounds(150, 124, 520, 380)
                        }
                        capture("ownership-small", dialog)
                        driver.withContext(OnDispatcher.EDT) {
                            driver
                                .cast(button("Go to Source").component, ServerCloseButton::class)
                                .doClick(0)
                        }
                    }
                    waitFor("Navigate to conflicting move", 10.seconds) {
                        driver.withContext(
                            OnDispatcher.EDT,
                            semantics = com.intellij.driver.model.LockSemantics.READ_ACTION,
                        ) {
                            driver
                                .cast(editor.editor, InsightEditor::class)
                                .getCaretModel()
                                .getOffset()
                        } == editor.text.indexOf("constellation", editor.text.indexOf("move "))
                    }
                    driver.invokeAction("Blood.Browser", now = false, component = editor.component)
                    ui.dialog(title = "WebAssembly · app.wasm") {
                        button("Close").shouldBe(present)
                        Thread.sleep(3200)
                        captureDialog("module", "WebAssembly · app.wasm")
                        val d = driver.cast(component, Window::class)
                        driver.withContext(OnDispatcher.EDT) { d.setBounds(150, 120, 510, 450) }
                        Thread.sleep(650)
                        captureDialog("module-small", "WebAssembly · app.wasm")
                        val close = driver.cast(button("Close").component, ServerCloseButton::class)
                        driver.withContext(OnDispatcher.EDT) { close.doClick(0) }
                    }
                }
                for (light in listOf(false, true)) {
                    if (light) {
                        ideFrame {
                            driver.withContext(OnDispatcher.EDT) {
                                val themes = driver.utility(PreviewThemes::class).getInstance()
                                themes.setAutodetect(false)
                                themes.setCurrentUIThemeLookAndFeel(themes.getDefaultLightLaf())
                                themes.updateUI()
                            }
                        }
                        Thread.sleep(1100)
                    }
                    for ((name, title) in
                        listOf(
                            "bench" to "Blood Benchmarks",
                            "timeline" to "VM Execution Timeline",
                        )) {
                        openFile("$name.txt", singleProject(), waitForCodeAnalysis = false)
                        ideFrame {
                            val editor = codeEditorForFile("$name.txt")
                            editor.setFocus()
                            val length = editor.text.length
                            driver.withContext(
                                OnDispatcher.EDT,
                                semantics = com.intellij.driver.model.LockSemantics.WRITE_ACTION,
                            ) {
                                driver
                                    .cast(editor.editor, InsightEditor::class)
                                    .getSelectionModel()
                                    .setSelection(0, length)
                            }
                            driver.invokeAction(
                                "Blood.Report",
                                now = false,
                                component = editor.component,
                            )
                            ui.dialog(title = title) {
                                button("Done").shouldBe(present)
                                val d = driver.cast(component, Window::class)
                                fun press(label: String) {
                                    val btn =
                                        driver.cast(
                                            button(label).component,
                                            ServerCloseButton::class,
                                        )
                                    driver.withContext(OnDispatcher.EDT) { btn.doClick(0) }
                                }
                                if (name == "timeline") {
                                    press("Next")
                                    press("Next")
                                }
                                Thread.sleep(600)
                                captureDialog(if (light) "$name-light" else name, title)
                                driver.withContext(OnDispatcher.EDT) {
                                    d.setBounds(160, 140, 520, if (name == "bench") 360 else 475)
                                }
                                Thread.sleep(600)
                                if (!light) captureDialog("$name-small", title)
                                press("Done")
                            }
                        }
                    }
                }
                openFile("witness.txt", singleProject(), waitForCodeAnalysis = false)
                ideFrame {
                    val editor = codeEditorForFile("witness.txt")
                    editor.setFocus()
                    val length = editor.text.length
                    driver.withContext(
                        OnDispatcher.EDT,
                        semantics = com.intellij.driver.model.LockSemantics.WRITE_ACTION,
                    ) {
                        driver
                            .cast(editor.editor, InsightEditor::class)
                            .getSelectionModel()
                            .setSelection(0, length)
                    }
                    driver.invokeAction("Blood.Witness", now = false, component = editor.component)
                    ui.dialog(title = "Verification Explorer") {
                        button("Play").shouldBe(present)
                        val d = driver.cast(component, Window::class)
                        fun press(name: String) {
                            val btn = driver.cast(button(name).component, ServerCloseButton::class)
                            driver.withContext(OnDispatcher.EDT) { btn.doClick(0) }
                        }
                        press("Next")
                        capture("verification", d)
                        driver.withContext(OnDispatcher.EDT) { d.setBounds(120, 90, 540, 475) }
                        press("Play")
                        button("Pause").shouldBe(present)
                        Thread.sleep(3000)
                        button("Play").shouldBe(present)
                        capture("verification-small", d)
                        press("Done")
                    }
                }
            }
    }
}

@Remote("com.intellij.openapi.editor.Editor")
interface InsightEditor {
    fun getSelectionModel(): InsightSelection

    fun getCaretModel(): InsightCaret
}

@Remote("com.intellij.openapi.editor.CaretModel")
interface InsightCaret {
    fun getOffset(): Int
}

@Remote("com.intellij.openapi.editor.SelectionModel")
interface InsightSelection {
    fun setSelection(a: Int, b: Int)
}

fun captureDialog(name: String, title: String) {
    if (System.getenv("BLOOD_SCREENSHOTS") != "true") return
    val output =
        Files.createDirectories(Path.of(System.getenv("BLOOD_UI_OUTPUT") ?: "build/gallery"))

    val lookup =
        ProcessBuilder(
                "/usr/bin/swift",
                "-e",
                """
                            import CoreGraphics
                            let list = CGWindowListCopyWindowInfo([.optionOnScreenOnly, .excludeDesktopElements], kCGNullWindowID) as? [[String:Any]] ?? []
                            for window in list where window["kCGWindowName"] as? String == CommandLine.arguments[1] {
                                if let id = window["kCGWindowNumber"] as? Int { print(id); break }
                            }
                        """,
                title,
            )
            .start()
    val id = lookup.inputStream.bufferedReader().readText().trim().toIntOrNull()
    check(lookup.waitFor() == 0 && id != null) {
        "Could not locate $title"
    }
    check(
        ProcessBuilder(
                "/usr/sbin/screencapture",
                "-x",
                "-o",
                "-l",
                id.toString(),
                output.resolve("$name.png").toString(),
            )
            .start()
            .waitFor() == 0
    )
}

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
import java.nio.file.*
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

class MigrationDriverTest {
    @Test
    fun reviewMissingSources() =
        review(
            "Review Grant Sources",
            "grants",
            """        Grant { via: ["http", "tls"]""",
            """Package {
    name: "hello"
    entry: "hello.main"
    toolchain: "0.0.26"
    deps: [Dep { name: "http", source: .Blood }]
    grants: [
        Grant { via: ["http", "schedule"], caps: [.Clock] }
        Grant { via: ["http", "tls"], caps: [.Fs] }
        Grant { via: ["http", "tls.io"], caps: [.Fs, .Net] }
    ]
}
""",
        )

    @Test
    fun reviewRemovedBackends() =
        review(
            "Review Removed Backends",
            "backends",
            """        Dep { name: "tls.openssl", """,
            """Package {
    name: "hello"
    entry: "hello.main"
    toolchain: "0.0.27"
    deps: [
        Dep { name: "crypto.openssl", source: .Blood, allow_ffi: true }
        Dep { name: "tls.openssl", source: .Blood, allow_ffi: true, caps: [.Fs, .Random] }
    ]
}
""",
        )

    @Test
    fun reviewRandomCapability() =
        review(
            "Review Package Permissions",
            "permissions",
            """        Grant { via: ["storage", """,
            """Package {
    name: "hello"
    entry: "hello.main"
    toolchain: "0.0.28"
    deps: [
        Dep { name: "crypto.awslc", source: .Blood, allow_ffi: true }
    ]
    grants: [
        Grant { via: ["storage", "crypto.awslc"], source: .Blood, allow_ffi: true }
    ]
}
""",
        )

    private fun review(title: String, scenario: String, second: String, manifest: String) {
        val root = Files.createTempDirectory("blood-ui").resolve("hello")
        Path.of("samples/hello").toFile().copyRecursively(root.toFile())
        Files.writeString(root.resolve("package.blood"), manifest)
        Files.createDirectories(root.resolve(".idea"))
        Files.writeString(
            root.resolve(".idea/workspace.xml"),
            """<project version="4"><component name="BloodSettings"><option name="server" value="false"/></component></project>""",
        )
        Starter.newContext(
                "bloodMigration-$scenario",
                TestCase(
                    driverIde(),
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
                ideFrame {
                    val editor = codeEditorForFile("main.blood")
                    waitFor("Package indexed", 120.seconds) {
                        !driver.service(BloodDumb::class, requireNotNull(project)).isDumb()
                    }
                    editor.setFocus()
                    driver.invokeAction("Blood.Migrate", now = false, component = editor.component)
                    ui.dialog(title = "Migrate Blood Compiler Version") {
                        val preview = button("Preview Migration")
                        preview.shouldBe(present)
                        Thread.sleep(700)
                        captureDialog(
                            "blood30-migration-$scenario",
                            "Migrate Blood Compiler Version",
                        )
                        val action = driver.cast(preview.component, ServerCloseButton::class)
                        driver.withContext(OnDispatcher.EDT) { action.doClick(0) }
                    }
                    ui.dialog(title = title) {
                        val next = button("Next")
                        next.shouldBe(present)
                        val dialog = driver.cast(component, Window::class)
                        val advance = driver.cast(next.component, ServerCloseButton::class)
                        driver.withContext(OnDispatcher.EDT) {
                            dialog.setBounds(130, 120, 535, 380)
                            advance.doClick(0)
                        }
                        Thread.sleep(700)
                        captureDialog("blood30-$scenario", title)
                        val go =
                            driver.cast(button("Go to Source").component, ServerCloseButton::class)
                        driver.withContext(OnDispatcher.EDT) { go.doClick(0) }
                    }
                    val opened = codeEditorForFile("package.blood")
                    waitFor("Navigate to the second migration issue", 10.seconds) {
                        driver.withContext(
                            OnDispatcher.EDT,
                            semantics = com.intellij.driver.model.LockSemantics.READ_ACTION,
                        ) {
                            driver
                                .cast(opened.editor, InsightEditor::class)
                                .getCaretModel()
                                .getOffset()
                        } == manifest.indexOf(second)
                    }
                    check(Files.readString(root.resolve("package.blood")) == manifest)
                }
            }
    }
}

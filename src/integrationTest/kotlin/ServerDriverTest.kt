import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.*
import com.intellij.driver.sdk.ui.*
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
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS

class ServerDriverTest {
    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun failedStartup() {
        val root = Files.createTempDirectory("blood-startup").resolve("hello")
        Path.of("samples/hello").toFile().copyRecursively(root.toFile())
        Files.createDirectories(root.resolve(".idea"))
        val binary = root.resolve("blood wrapper")
        Files.writeString(
            binary,
            """#!/bin/sh
echo start >> starts
echo 'Could not start dynamically linked executable' >&2
exit 127
""",
        )
        check(binary.toFile().setExecutable(true))
        Files.writeString(
            root.resolve(".idea/workspace.xml"),
            """<project version="4">
<component name="BloodSettings"><option name="compiler" value="${binary.toString().replace("&","&amp;")}"/></component>
</project>""",
        )
        val launches = root.resolve("starts")
        Starter.newContext(
                "bloodServer",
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
                openFile("main.blood", singleProject(), waitForCodeAnalysis = false)
                ideFrame {
                    val frame = driver.cast(component, Window::class)
                    driver.withContext(OnDispatcher.EDT) {
                        frame.setBounds(60, 55, 960, 620)
                        frame.toFront()
                    }
                    waitFor("Blood startup failed", 60.seconds) { Files.exists(launches) }
                    fun link(name: String) =
                        x("//div[@class='ActionHyperlinkLabel' and @accessiblename='$name']")
                    fun activate(name: String) {
                        val action = driver.cast(link(name).component, ServerLink::class)
                        driver.withContext(OnDispatcher.EDT) { action.doClick() }
                    }
                    val log = link("Show Log")
                    waitFor("Blood failure panel", 30.seconds) { log.present() }
                    driver.invokeAction("CloseAllNotifications", now = false, component = component)
                    if (System.getenv("BLOOD_SCREENSHOTS") == "true")
                        takeScreenshot("server-paused")
                    activate("Show Log")
                    ui.dialog(title = "Blood Language Server Log") {
                        val body = x("//div[@accessiblename='Blood language server log']")
                        body.shouldBe(present)
                        val text = driver.cast(body.component, ServerLogText::class).getText()
                        check("Could not start dynamically linked executable" in text) { text }
                        check("blood wrapper" in text)
                        if (System.getenv("BLOOD_SCREENSHOTS") == "true")
                            takeScreenshot("server-log")
                        val close = driver.cast(button("Close").component, ServerCloseButton::class)
                        driver.withContext(OnDispatcher.EDT) { close.doClick(0) }
                    }
                    check(Files.readAllLines(launches).size == 1)
                    activate("Retry")
                    waitFor("Exactly one manual retry", 20.seconds) {
                        Files.readAllLines(launches).size == 2
                    }
                    waitFor("Failure panel returns", 20.seconds) { log.present() }
                    check(Files.readAllLines(launches).size == 2)

                    // Repair the same executable in place, without changing the settings.
                    val compiler = System.getenv("BLOOD_TEST_SERVER") ?: return@ideFrame
                    Files.createSymbolicLink(root.resolve("real-blood"), Path.of(compiler))
                    Files.writeString(
                        binary,
                        """#!/bin/sh
echo start >> starts
exec ./real-blood "$@"
""",
                    )
                    activate("Retry")
                    waitFor("Repaired Blood server starts", 20.seconds) {
                        Files.readAllLines(launches).size == 3 && !log.present()
                    }
                    openFile("package.blood", singleProject(), waitForCodeAnalysis = true)
                    check(Files.readAllLines(launches).size == 3)
                    check(!log.present())
                }
            }
    }
}

@Remote("javax.swing.JButton")
interface ServerCloseButton {
    fun doClick(pressTime: Int)
}

@Remote("com.intellij.ui.HyperlinkLabel")
interface ServerLink {
    fun doClick()
}

@Remote("javax.swing.JTextArea")
interface ServerLogText {
    fun getText(): String
}

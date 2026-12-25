import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.*
import com.intellij.driver.sdk.ui.*
import com.intellij.driver.sdk.ui.components.common.codeEditorForFile
import com.intellij.driver.sdk.ui.components.common.editor.completionList
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.*
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.remote.Window
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.models.*
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.LocalProjectInfo
import com.intellij.ide.starter.runner.Starter
import com.intellij.tools.ide.starter.product.clion.CLion
import com.intellij.tools.ide.starter.product.goland.GoLand
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import com.intellij.tools.ide.starter.product.pycharm.PyCharm
import com.intellij.tools.ide.starter.product.rubymine.RubyMine
import java.nio.file.*
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

class BloodUiTest {
    @Test
    fun editAndComplete() {
        val root = Files.createTempDirectory("blood-ui").resolve("hello")
        Path.of("samples/hello").toFile().copyRecursively(root.toFile())
        Files.createDirectories(root.resolve(".idea"))
        Files.writeString(
            root.resolve(".idea/workspace.xml"),
            """<project version="4"><component name="RunManager" selected="BloodRun.Hello">
 <configuration name="Hello" type="BloodRun" factoryName="BloodRun">
 <option name="serverId" value="blood-debug"/>
 <option name="workingDirectory" value="${root.toString().replace("&","&amp;")}"/>
 <method v="2"/>
 </configuration>
 <configuration name="Blood tests" type="BloodRun" factoryName="BloodRun" verb="test">
 <option name="workingDirectory" value="${root.toString().replace("&","&amp;")}"/>
 <method v="2"/>
 </configuration></component></project>""",
        )
        val product =
            when (System.getProperty("blood.test.ide.product")) {
                "CL" -> IdeInfo.CLion
                "PY" -> IdeInfo.PyCharm
                "GO" -> IdeInfo.GoLand
                "RM" -> IdeInfo.RubyMine
                else -> IdeInfo.IdeaUltimate
            }
        Starter.newContext(
                "bloodEditor",
                TestCase(
                    product.copy(version = "2025.2", buildNumber = ""),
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
                        "org.jetbrains.plugins.fullLine",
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
                    val editor = codeEditorForFile("main.blood")
                    editor.setFocus()
                    waitFor("Sample is loaded", 30.seconds) { editor.text.contains("pub fn greet") }
                    val frame = driver.cast(component, Window::class)
                    waitFor("Indexing completed", 120.seconds) {
                        !driver.service(BloodDumb::class, requireNotNull(project)).isDumb()
                    }
                    driver.withContext(OnDispatcher.EDT) {
                        frame.setBounds(60, 55, 1080, 680)
                        frame.toFront()
                        driver.cast(editor.editor, BloodEditor::class).setFontSize(18)
                    }
                    fun capture(
                        name: String,
                        target: com.intellij.driver.sdk.ui.remote.Component = component,
                    ) {
                        Thread.sleep(1300)
                        if (System.getenv("BLOOD_SCREENSHOTS") == "true") {
                            val rect = driver.withContext(OnDispatcher.EDT) { target.getBounds() }
                            val output = Files.createDirectories(Path.of("build/gallery"))
                            check(
                                ProcessBuilder(
                                        "/usr/sbin/screencapture",
                                        "-x",
                                        "-R" +
                                            listOf(rect.x, rect.y, rect.width, rect.height)
                                                .joinToString(","),
                                        output.resolve("$name.png").toString(),
                                    )
                                    .start()
                                    .waitFor() == 0
                            )
                        } else if (System.getenv("CI") == "true") driver.takeScreenshot(name)
                    }
                    driver.invokeAction("HideAllWindows", now = false, component = editor.component)
                    Thread.sleep(11500)
                    driver.withContext(OnDispatcher.EDT) { frame.toFront() }
                    editor.setFocus()
                    capture("editor")
                    editor.moveCaretToOffset(editor.text.lastIndexOf("greet()") + 3)
                    driver.invokeAction("CodeCompletion", now = false, component = editor.component)
                    waitFor("Blood completion", 30.seconds) { completionList().present() }
                    capture("completion")
                    driver.invokeAction("EditorEscape", now = false, component = editor.component)
                    Thread.sleep(600)
                    driver.invokeAction("Blood.Settings", now = false, component = editor.component)
                    ui.dialog(title = "Settings", titleContains = true) {
                        button("Detect").shouldBe(present)
                        capture("settings", component)
                        val settings = driver.cast(component, Window::class)
                        driver.withContext(OnDispatcher.EDT) {
                            settings.setBounds(72, 64, 840, 610)
                        }
                        if (System.getenv("BLOOD_DEBUG_TEST") == "true") button("Detect").click()
                        capture("compact", component)
                        val field = textField { byAccessibleName("Blood executable") }
                        val longPath =
                            root
                                .resolve("Project Tools/Blood SDKs/0.0.23/Release/bin/blood")
                                .toString()
                        field.text = longPath
                        check(field.text == longPath)
                        capture("long-path", component)
                        if (System.getenv("BLOOD_INSTALL_TEST") == "true") {
                            button("Install Blood 0.0.23…").click()
                            waitFor("Installed compiler is selected", 120.seconds) {
                                field.text != longPath &&
                                    Files.isExecutable(Path.of(field.text)) &&
                                    Files.isRegularFile(Path.of(field.text))
                            }
                            capture("installed", component)
                        }
                        button("Cancel").click()
                    }
                    if (
                        System.getenv("BLOOD_DEBUG_TEST") == "true" || System.getenv("CI") == "true"
                    ) {
                        val current = requireNotNull(project)
                        val runs = driver.service(BloodUiRunManager::class, current)
                        driver.withContext(OnDispatcher.EDT) {
                            runs.setSelectedConfiguration(
                                runs.getAllSettings().single { it.getName() == "Blood tests" }
                            )
                        }
                        editor.setFocus()
                        driver.invokeAction("Run", now = false, component = editor.component)
                        Thread.sleep(3500)
                        capture("test-launch")
                        fun results() =
                            driver.withContext(OnDispatcher.EDT) {
                                driver
                                    .utility(BloodUiRunContentManager::class)
                                    .getInstance(current)
                                    .getSelectedContent()
                                    ?.getExecutionConsole()
                                    ?.let {
                                        driver
                                            .cast(it, BloodUiTestConsole::class)
                                            .getResultsViewer()
                                    }
                            }
                        waitFor("Sample test completes", 45.seconds) {
                            results()?.let {
                                !it.isRunning() && it.getFinishedTestCount() == 1
                            } == true
                        }
                        check(results()!!.getFailedTestCount() == 0)
                        capture("tests")
                    }
                    if (System.getenv("BLOOD_DEBUG_TEST") == "true") {
                        editor.setFocus()
                        editor.moveCaretToOffset(editor.text.indexOf("std.sys.Stdio.write_out"))
                        driver.invokeAction("ToggleLineBreakpoint", component = editor.component)
                        val runs = driver.service(BloodUiRunManager::class, requireNotNull(project))
                        driver.withContext(OnDispatcher.EDT) {
                            runs.setSelectedConfiguration(
                                runs.getAllSettings().single { it.getName() == "Hello" }
                            )
                        }
                        editor.setFocus()
                        driver.invokeAction("Debug", now = false, component = editor.component)

                        val manager =
                            driver.service(BloodUiDebuggerManager::class, requireNotNull(project))
                        waitFor("Break on main.blood line 8", 60.seconds) {
                            manager.getDebugSessions().singleOrNull()?.let {
                                it.isSuspended() && it.getCurrentPosition()?.getLine() == 7
                            } == true
                        }
                        capture("debug")
                        driver.invokeAction("Resume", component = editor.component)
                        waitFor("Program exited", 20.seconds) {
                            manager.getDebugSessions().singleOrNull()?.isStopped() != false
                        }
                    }
                }
            }
    }
}

@Remote("com.intellij.openapi.project.DumbService")
interface BloodDumb {
    fun isDumb(): Boolean
}

@Remote("com.intellij.openapi.editor.impl.EditorImpl")
interface BloodEditor {
    fun setFontSize(size: Int)
}

@Remote("com.intellij.xdebugger.XDebuggerManager", plugin = "dev.jetplugins.blood")
interface BloodUiDebuggerManager {
    fun getCurrentSession(): BloodUiDebugSession?

    fun getDebugSessions(): Array<BloodUiDebugSession>
}

@Remote("com.intellij.xdebugger.XDebugSession", plugin = "dev.jetplugins.blood")
interface BloodUiDebugSession {
    fun isSuspended(): Boolean

    fun isStopped(): Boolean

    fun getCurrentPosition(): BloodUiSourcePosition?
}

@Remote("com.intellij.xdebugger.XSourcePosition", plugin = "dev.jetplugins.blood")
interface BloodUiSourcePosition {
    fun getLine(): Int
}

@Remote("com.intellij.execution.RunManager")
interface BloodUiRunManager {
    fun getAllSettings(): Array<BloodUiRunSettings>

    fun setSelectedConfiguration(settings: BloodUiRunSettings)
}

@Remote("com.intellij.execution.RunnerAndConfigurationSettings")
interface BloodUiRunSettings {
    fun getName(): String
}

@Remote("com.intellij.execution.ui.RunContentManager")
interface BloodUiRunContentManager {
    fun getInstance(project: Project): BloodUiRunContentManager

    fun getSelectedContent(): BloodUiRunContent?
}

@Remote("com.intellij.execution.ui.RunContentDescriptor")
interface BloodUiRunContent {
    fun getExecutionConsole(): BloodUiExecutionConsole?
}

@Remote("com.intellij.execution.ui.ExecutionConsole") interface BloodUiExecutionConsole

@Remote(
    "com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView",
    plugin = "dev.jetplugins.blood",
)
interface BloodUiTestConsole {
    fun getResultsViewer(): BloodUiTestResults
}

@Remote(
    "com.intellij.execution.testframework.sm.runner.ui.SMTestRunnerResultsForm",
    plugin = "dev.jetplugins.blood",
)
interface BloodUiTestResults {
    fun isRunning(): Boolean

    fun getFinishedTestCount(): Int

    fun getFailedTestCount(): Int

    fun getIgnoredTestCount(): Int
}

import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.*
import com.intellij.driver.sdk.ui.*
import com.intellij.driver.sdk.ui.components.common.codeEditorForFile
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.*
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.remote.Component
import com.intellij.driver.sdk.ui.remote.Window
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.models.*
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.LocalProjectInfo
import com.intellij.ide.starter.runner.Starter
import java.nio.file.*
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

class PreviewDriverTest {
    @Test
    fun preview() {
        if (System.getenv("BLOOD_UI_ARCHIVES") == null) return
        val root =
            if (System.getenv("BLOOD_UI_CAPTURE") != null)
                Files.createTempDirectory(Path.of("/tmp"), "ui").resolve("harbor")
            else Files.createTempDirectory("delivery").resolve("harbor")
        Path.of("samples/ui").toFile().copyRecursively(root.toFile())
        Starter.newContext(
                "bloodPreview",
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
                waitForBloodProject()
                openFile("checklist.blood", singleProject(), waitForCodeAnalysis = false)
                ideFrame {
                    val editor = codeEditorForFile("checklist.blood")
                    val frame = driver.cast(component, Window::class)
                    val contextProject = requireNotNull(project)
                    waitFor("Project indexed", 120.seconds) {
                        !driver.service(BloodDumb::class, contextProject).isDumb()
                    }
                    driver.withContext(OnDispatcher.EDT) {
                        // Keep the interactive canvas on the hosted 1024 × 768 desktops.
                        if (System.getenv("RUNNER_OS") in listOf("Windows", "macOS"))
                            frame.setBounds(0, 30, 1024, 660)
                        else frame.setBounds(90, 76, 1280, 800)
                        frame.toFront()
                        driver.cast(editor.editor, BloodEditor::class).setFontSize(14)
                    }
                    Thread.sleep(3500)
                    editor.setFocus()
                    driver.invokeAction("Blood.Preview", now = false, component = editor.component)
                    // Use the actual Swing actions for toolbar buttons. Reserve native
                    // mouse input for the browser and keyboard input for the chooser.
                    fun press(target: Component) {
                        val button = driver.cast(target, PreviewButton::class)
                        driver.withContext(OnDispatcher.EDT) {
                            check(button.isEnabled())
                            button.doClick(0)
                        }
                    }
                    fun capture(name: String) {
                        val capture = System.getenv("BLOOD_UI_CAPTURE") ?: return
                        val process =
                            ProcessBuilder(
                                    capture,
                                    Path.of(System.getenv("BLOOD_UI_OUTPUT"), "$name.png")
                                        .toString(),
                                )
                                .start()
                        check(process.waitFor() == 0)
                    }
                    Thread.sleep(4000)
                    capture("building")
                    waitFor("Browser rendered a Blood frame", 150.seconds) {
                        x("//div[starts-with(@accessiblename,'Blood / Wasm')]").present()
                    }
                    driver.invokeAction(
                        "CloseAllNotifications",
                        now = false,
                        component = editor.component,
                    )
                    for (visible in listOf(true, false)) {
                        driver.withContext(OnDispatcher.EDT) {
                            val win =
                                driver
                                    .utility(PreviewWindows::class)
                                    .getInstance(contextProject)
                                    .getToolWindow("Project")
                            if (visible) win.show(null) else win.hide(null)
                        }
                        Thread.sleep(600)
                        if (visible)
                            driver.withContext(OnDispatcher.EDT) {
                                val win =
                                    driver
                                        .utility(PreviewWindows::class)
                                        .getInstance(contextProject)
                                        .getToolWindow("Project")
                                win.stretchWidth(235 - win.getDecorator().width)
                            }
                        Thread.sleep(1200)
                        capture(if (visible) "project" else "focus")
                    }
                    press(x("//div[@accessiblename='Save preview PNG']").component)
                    waitFor("Viewport exported", 15.seconds) {
                        root.toFile().listFiles()!!.any {
                            it.extension == "png" && it.length() > 1000
                        }
                    }
                    val canvas = x("//div[@accessiblename='Interactive Blood preview']")
                    val origin = canvas.component.getLocationOnScreen()
                    val robot = driver.new(PreviewRobot::class)
                    val window = driver.cast(component, PreviewFrame::class)
                    val windowsRunner = System.getenv("RUNNER_OS") == "Windows"
                    driver.withContext(OnDispatcher.EDT) {
                        // The Windows runner console can cover even an active IDE.
                        if (windowsRunner) window.setAlwaysOnTop(true)
                        frame.toFront()
                    }
                    // Activate the IDE through the editor before sending a native canvas click.
                    if (
                        windowsRunner ||
                            System.getenv("RUNNER_OS") == "macOS" &&
                                !driver.withContext(OnDispatcher.EDT) { window.isActive() }
                    ) {
                        val location = editor.component.getLocationOnScreen()
                        robot.mouseMove(location.x + 110, location.y + 55)
                        robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
                        robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
                    }
                    waitFor("Preview window is active", 15.seconds) {
                        driver.withContext(OnDispatcher.EDT) { window.isActive() }
                    }
                    robot.mouseMove(origin.x + 105, origin.y + 254)
                    Thread.sleep(150)
                    robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
                    robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
                    robot.mouseMove(origin.x + 5, origin.y + 5)
                    Thread.sleep(900)
                    capture("clicked")
                    press(x("//div[@accessiblename='Save preview PNG']").component)
                    waitFor("Changed viewport exported", 15.seconds) {
                        root.toFile().listFiles()!!.count {
                            it.extension == "png" && it.length() > 1000
                        } == 2
                    }
                    val images =
                        root
                            .toFile()
                            .listFiles()!!
                            .filter { it.extension == "png" }
                            .map { it.readBytes() }
                    check(!images[0].contentEquals(images[1])) {
                        "Click did not change preview pixels"
                    }
                    press(x("//div[@accessiblename='Preview tools']").component)
                    Thread.sleep(750)
                    capture("tools")
                    @Suppress("OPT_IN_USAGE")
                    keyboard {
                        key(java.awt.event.KeyEvent.VK_HOME)
                        repeat(6) { key(java.awt.event.KeyEvent.VK_DOWN) }
                        key(java.awt.event.KeyEvent.VK_ENTER)
                    }
                    waitFor("A visual baseline is saved", 15.seconds) {
                        x("//div[@accessiblename='Reference saved']").present()
                    }
                    press(x("//div[@accessiblename='Preview tools']").component)
                    Thread.sleep(600)
                    @Suppress("OPT_IN_USAGE")
                    keyboard {
                        key(java.awt.event.KeyEvent.VK_HOME)
                        key(java.awt.event.KeyEvent.VK_DOWN)
                        key(java.awt.event.KeyEvent.VK_ENTER)
                    }
                    waitFor("Ready to pick", 10.seconds) {
                        x("//div[starts-with(@accessiblename,'Click a control')]").present()
                    }
                    Thread.sleep(500)
                    robot.mouseMove(origin.x + 105, origin.y + 254)
                    robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
                    robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
                    ui.dialog(title = "Preview Control") {
                        if (windowsRunner)
                            driver.withContext(OnDispatcher.EDT) { window.setAlwaysOnTop(false) }
                        button("Update Source").shouldBe(present)
                        Thread.sleep(500)
                        captureDialog("preview-control", "Preview Control")
                        val field =
                            driver.cast(
                                x("//div[@class='JBTextField']").component,
                                PreviewText::class,
                            )
                        driver.withContext(
                            OnDispatcher.EDT,
                            semantics = com.intellij.driver.model.LockSemantics.WRITE_ACTION,
                        ) {
                            field.setText("Documentation reviewed")
                        }
                        press(button("Update Source").component)
                    }
                    waitFor("Edited label is in the editor", 10.seconds) {
                        editor.text.contains("Documentation reviewed")
                    }
                    // A bad fixture must leave the interactive canvas available.
                    val catalog = root.resolve("blood-pro-ui.toml")
                    val original = Files.readString(catalog)
                    Files.writeString(
                        catalog,
                        original.replace("Model {}", "Model { missing_field: 12 }"),
                    )
                    press(button("Rebuild").component)
                    waitFor("Failed compilation keeps the previous view", 120.seconds) {
                        x("//div[starts-with(@accessiblename,'Build failed')]").present()
                    }
                    check(canvas.present())
                    capture("failed")
                    Files.writeString(
                        catalog,
                        original.replace("size = \"Fit\"", "size = \"390 × 844\""),
                    )
                    press(button("Rebuild").component)
                    waitFor("Valid fixture restores preview", 120.seconds) {
                        x("//div[starts-with(@accessiblename,'Blood / Wasm')]").present()
                    }
                    if (System.getenv("BLOOD_UI_CAPTURE") != null) {
                        driver.withContext(OnDispatcher.EDT) {
                            val themes = driver.utility(PreviewThemes::class).getInstance()
                            themes.setAutodetect(false)
                            themes.setCurrentUIThemeLookAndFeel(themes.getDefaultLightLaf())
                            themes.updateUI()
                            frame.setBounds(90, 76, 980, 660)
                        }
                        Thread.sleep(1800)
                        capture("small")
                        driver.withContext(OnDispatcher.EDT) { frame.setBounds(90, 76, 1280, 800) }
                        Thread.sleep(900)
                        capture("preview-compact")
                    }
                    press(x("//div[@accessiblename='Stop preview']").component)
                    waitFor("Stopped", 10.seconds) {
                        x("//div[@accessiblename='Preview stopped']").present()
                    }
                    editor.setFocus()
                    driver.invokeAction("Blood.Settings", now = false, component = editor.component)
                    ui.dialog(title = "Settings", titleContains = true) {
                        button("Install Blood 0.0.30…").shouldBe(present)
                        val settings = driver.cast(component, Window::class)
                        driver.withContext(OnDispatcher.EDT) {
                            settings.setBounds(70, 75, 960, 700)
                        }
                        Thread.sleep(800)
                        val title =
                            driver.withContext(OnDispatcher.EDT) {
                                driver.cast(component, PreviewSettingsDialog::class).getTitle()
                            }
                        captureDialog("blood30-settings", title)
                        press(button("Cancel").component)
                    }
                }
            }
    }
}

@Remote("com.intellij.openapi.wm.ToolWindowManager")
interface PreviewWindows {
    fun getInstance(project: Project): PreviewWindows

    fun getToolWindow(id: String): PreviewWindow
}

@Remote("com.intellij.openapi.wm.impl.ToolWindowImpl")
interface PreviewWindow {
    fun show(callback: Runnable?)

    fun hide(callback: Runnable?)

    fun stretchWidth(delta: Int)

    fun getDecorator(): com.intellij.driver.sdk.ui.remote.Component
}

@Remote("java.awt.Window")
interface PreviewFrame {
    fun isActive(): Boolean

    fun setAlwaysOnTop(value: Boolean)
}

@Remote("javax.swing.JButton")
interface PreviewButton {
    fun isEnabled(): Boolean

    fun doClick(pressTime: Int)
}

@Remote("java.awt.Robot")
interface PreviewRobot {
    fun mouseMove(x: Int, y: Int)

    fun mousePress(mask: Int)

    fun mouseRelease(mask: Int)
}

@Remote("com.intellij.ide.ui.LafManager")
interface PreviewThemes {
    fun getInstance(): PreviewThemes

    fun setAutodetect(enabled: Boolean)

    fun getDefaultLightLaf(): PreviewTheme

    fun setCurrentUIThemeLookAndFeel(theme: PreviewTheme)

    fun updateUI()
}

@Remote("com.intellij.ide.ui.laf.UIThemeLookAndFeelInfo") interface PreviewTheme

@Remote("javax.swing.text.JTextComponent")
interface PreviewText {
    fun setText(value: String)
}

@Remote("java.awt.Dialog")
interface PreviewSettingsDialog {
    fun getTitle(): String
}

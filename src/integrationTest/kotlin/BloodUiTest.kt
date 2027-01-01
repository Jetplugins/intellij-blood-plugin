import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.LockSemantics
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.*
import com.intellij.driver.sdk.ui.*
import com.intellij.driver.sdk.ui.components.common.codeEditorForFile
import com.intellij.driver.sdk.ui.components.common.dialogs.newProjectDialog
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
import java.nio.file.*
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

class BloodUiTest {
    @Test
    fun editAndComplete() {
        val root = Files.createTempDirectory("blood-ui").resolve("hello")
        Path.of("samples/hello").toFile().copyRecursively(root.toFile())
        val main = root.resolve("main.blood")
        Files.writeString(
            main,
            Files.readString(main)
                .replace(
                    "    std.sys.Stdio.write_out(greet())?",
                    """    let message = greet()
    let answer = 42u64
    let status = Option.Some(answer)
    std.sys.Stdio.write_out(message)?
    assert status is .Some(42)""",
                ) +
                "\n// Two matches keep basic completion open for inspection.\npriv fn greeting() -> str { \"Welcome\" }\n",
        )
        Files.writeString(
            root.resolve("pricing.blood"),
            """namespace hello

priv fn total(mut price: u64, move quantity: Vec<u64>) -> u64 {
    price = price * quantity.len()
    price
}
""",
        )
        Files.writeString(
            root.resolve("invoice.blood"),
            """namespace hello

/// Calculate the invoice total.
priv fn invoice() -> u64 {
    let price = 20u64
    let quantity = Vec.new<u64>()
    total(mut price, move quantity)
}
""",
        )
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
        Starter.newContext(
                "bloodEditor",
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
                openFile("main.blood", singleProject(), waitForCodeAnalysis = false)
                // The runner's Dock or taskbar can cover the dialog's bottom row.
                fun closeDialog(
                    dialog: Window,
                    button: com.intellij.driver.sdk.ui.remote.Component,
                ) {
                    val action = cast(button, ServerCloseButton::class)
                    withContext(OnDispatcher.EDT) {
                        check(button.isEnabled())
                        action.doClick(0)
                    }
                    waitFor("Dialog closed", 10.seconds) {
                        withContext(OnDispatcher.EDT) { !dialog.isShowing() }
                    }
                }
                fun capture(
                    name: String,
                    target: com.intellij.driver.sdk.ui.remote.Component,
                ) {
                    Thread.sleep(1300)
                    if (System.getenv("BLOOD_SCREENSHOTS") == "true") {
                        val rect = withContext(OnDispatcher.EDT) { target.getBounds() }
                        val output =
                            Files.createDirectories(
                                Path.of(System.getenv("BLOOD_UI_OUTPUT") ?: "build/gallery")
                            )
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
                    } else if (System.getenv("CI") == "true") takeScreenshot(name)
                }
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
                    driver.invokeAction("HideAllWindows", now = false, component = editor.component)
                    Thread.sleep(11500)
                    driver.withContext(OnDispatcher.EDT) { frame.toFront() }
                    editor.setFocus()
                    capture("editor", component)
                    if (System.getenv("BLOOD_SCREENSHOTS") == "true") {
                        driver.invokeAction(
                            "FileStructurePopup",
                            now = false,
                            component = editor.component,
                        )
                        capture("outline", component)
                        @Suppress("OPT_IN_USAGE")
                        keyboard { key(java.awt.event.KeyEvent.VK_ESCAPE) }
                        Thread.sleep(500)
                        editor.setFocus()
                    }
                    editor.moveCaretToOffset(editor.text.lastIndexOf("greet()") + 3)
                    val content =
                        driver.cast(editor.editor, BloodEditor::class).getContentComponent()
                    waitFor("Main editor has keyboard focus", 20.seconds) {
                        driver.withContext(OnDispatcher.EDT) { content.isFocusOwner() }
                    }
                    driver.invokeAction("CodeCompletion", now = false, component = editor.component)
                    waitFor("Blood completion", 30.seconds) { completionList().present() }
                    capture("completion", component)
                    driver.invokeAction("EditorEscape", now = false, component = editor.component)
                    Thread.sleep(600)
                    driver.invokeAction("Blood.Settings", now = false, component = editor.component)
                    ui.dialog(title = "Settings", titleContains = true) {
                        button("Detect").shouldBe(present)
                        for (name in
                            listOf(
                                "Blood executable",
                                "Language server arguments",
                                "LLDB DAP executable",
                                "Formatter executable",
                                "Formatter arguments",
                            )) textField { byAccessibleName(name) }.shouldBe(present)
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
                                .resolve("Project Tools/Blood SDKs/0.0.30/Release/bin/blood")
                                .toString()
                        field.text = longPath
                        check(field.text == longPath)
                        capture("long-path", component)
                        if (System.getenv("BLOOD_INSTALL_TEST") == "true") {
                            button("Install Blood 0.0.30…").click()
                            waitFor("Installed compiler is selected", 600.seconds) {
                                field.text != longPath &&
                                    Files.isExecutable(Path.of(field.text)) &&
                                    Files.isRegularFile(Path.of(field.text))
                            }
                            capture("installed", component)
                        }
                        closeDialog(settings, button("Cancel").component)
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
                        capture("test-launch", component)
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
                        capture("tests", component)
                    }
                    if (System.getenv("BLOOD_DEBUG_TEST") == "true") {
                        driver.withContext(OnDispatcher.EDT) {
                            frame.setBounds(35, 25, 1100, 820)
                            frame.toFront()
                        }
                        editor.setFocus()
                        val manager =
                            driver.service(BloodUiDebuggerManager::class, requireNotNull(project))
                        editor.moveCaretToOffset(editor.text.indexOf("let status"))
                        driver.invokeAction("ToggleLineBreakpoint", component = editor.component)
                        fun breakpointReady(line: Int) =
                            driver.withContext(
                                OnDispatcher.EDT,
                                semantics = LockSemantics.READ_ACTION,
                            ) {
                                manager.getBreakpointManager().getAllBreakpoints().any {
                                    it.getSourcePosition()?.getLine() == line
                                }
                            }
                        waitFor("Conditional breakpoint registered", 12.seconds) {
                            breakpointReady(9)
                        }
                        driver.withContext(
                            OnDispatcher.EDT,
                            semantics = LockSemantics.WRITE_ACTION,
                        ) {
                            manager
                                .getBreakpointManager()
                                .getAllBreakpoints()
                                .single { it.getSourcePosition()?.getLine() == 9 }
                                .setCondition("answer == 0")
                        }
                        editor.moveCaretToOffset(editor.text.indexOf("std.sys.Stdio.write_out"))
                        driver.invokeAction("ToggleLineBreakpoint", component = editor.component)
                        waitFor("Output breakpoint registered", 12.seconds) { breakpointReady(10) }
                        val runs = driver.service(BloodUiRunManager::class, requireNotNull(project))
                        driver.withContext(OnDispatcher.EDT) {
                            runs.setSelectedConfiguration(
                                runs.getAllSettings().single { it.getName() == "Hello" }
                            )
                        }
                        editor.setFocus()
                        driver.invokeAction("Debug", now = false, component = editor.component)

                        waitFor(
                            "Skip false condition and break on main.blood line 11",
                            60.seconds,
                        ) {
                            manager.getDebugSessions().singleOrNull()?.let {
                                it.isSuspended() && it.getCurrentPosition()?.getLine() == 10
                            } == true
                        }
                        val variables = tree("//div[@class='XDebuggerTree' and @visible='true']")
                        waitFor("Locals group", 20.seconds) {
                            variables.collectExpandedPaths().any {
                                it.path.last().contains("Locals")
                            }
                        }
                        val locals =
                            variables.collectExpandedPaths().first {
                                it.path.last().contains("Locals")
                            }
                        driver.withContext(OnDispatcher.EDT) {
                            driver
                                .cast(variables.component, JTreeComponent::class)
                                .expandRow(locals.row)
                        }
                        waitFor("Rendered Blood values", 20.seconds) {
                            val values = variables.collectExpandedPaths().map { it.path.last() }
                            values.any {
                                it.contains("message") && it.contains("hello from hello")
                            } && values.any { it.contains("status") && it.contains("Some(42)") }
                        }
                        driver.withContext(OnDispatcher.EDT) {
                            val session =
                                driver.cast(
                                    manager.getDebugSessions().single(),
                                    BloodSessionImpl::class,
                                )
                            val expression =
                                driver.utility(BloodExpressionFactory::class).fromText("answer")
                            session
                                .getSessionTab()
                                .getWatchesView()
                                .addWatchExpression(expression, 0, false)
                        }
                        waitFor("Watch shows answer separately from Locals", 20.seconds) {
                            variables.collectExpandedPaths().any { entry ->
                                entry.path.none { it.contains("Locals") } &&
                                    entry.path.last().let {
                                        it.contains("answer") && it.contains("42")
                                    }
                            }
                        }
                        driver.withContext(OnDispatcher.EDT) {
                            val panel =
                                driver
                                    .utility(BloodToolWindows::class)
                                    .getInstance(requireNotNull(project))
                                    .getToolWindow("Debug")
                            panel.stretchHeight(325 - panel.getDecorator().height)
                        }
                        capture("debug", component)
                        driver.invokeAction("StepOver", component = editor.component)
                        waitFor("Step to assertion", 20.seconds) {
                            manager.getDebugSessions().singleOrNull()?.let {
                                it.isSuspended() && it.getCurrentPosition()?.getLine() == 11
                            } == true
                        }
                        driver.invokeAction("Resume", component = editor.component)
                        waitFor("Program exited", 20.seconds) {
                            manager.getDebugSessions().singleOrNull()?.isStopped() != false
                        }
                    }
                }
                if (System.getenv("BLOOD_LIGHT_TEST") == "true") {
                    withContext(OnDispatcher.EDT) {
                        val laf = utility(BloodThemes::class).getInstance()
                        laf.setAutodetect(false)
                        laf.setCurrentUIThemeLookAndFeel(laf.getDefaultLightLaf())
                        laf.updateUI()
                    }
                }
                openFile("pricing.blood", singleProject(), waitForCodeAnalysis = false)
                ideFrame {
                    val pricing = codeEditorForFile("pricing.blood")
                    waitFor("Pricing file indexed after debugger shutdown", 120.seconds) {
                        !driver.service(BloodDumb::class, requireNotNull(project)).isDumb()
                    }
                    pricing.setFocus()
                    pricing.moveCaretToOffset(pricing.text.indexOf("total(") + 2)
                    driver.invokeAction(
                        "ChangeSignature",
                        now = false,
                        component = pricing.component,
                    )
                    ui.dialog(title = "Change Blood Signature") {
                        val parameters = x("//div[@accessiblename='Blood parameters']")
                        parameters.shouldBe(present)
                        val table = driver.cast(parameters.component, BloodParameterTable::class)
                        driver.withContext(OnDispatcher.EDT) { table.requestFocusInWindow() }
                        waitFor("Signature table has keyboard focus", 15.seconds) {
                            driver.withContext(OnDispatcher.EDT) { table.isFocusOwner() }
                        }
                        // The table's own shortcut and accessible feedback are under test.
                        @Suppress("OPT_IN_USAGE")
                        keyboard {
                            hotKey(java.awt.event.KeyEvent.VK_ALT, java.awt.event.KeyEvent.VK_DOWN)
                        }
                        x(
                                "//div[@accessiblename='Proposed signature fn total(move quantity: Vec<u64>, mut price: u64)']"
                            )
                            .shouldBe(present)
                        capture("signature", component)
                        closeDialog(
                            driver.cast(component, Window::class),
                            button("Preview Changes").component,
                        )
                    }
                    ui.dialog(title = "Change Signature") {
                        button("Refactor").shouldBe(present)
                        capture("preview", component)
                        closeDialog(
                            driver.cast(component, Window::class),
                            button("Refactor").component,
                        )
                    }
                    waitFor("Declaration migrated", 60.seconds) {
                        pricing.text.contains("total(move quantity: Vec<u64>, mut price: u64)")
                    }
                    driver.invokeAction("SaveAll", component = pricing.component)
                    waitFor("Both changes saved", 20.seconds) {
                        Files.readString(root.resolve("pricing.blood"))
                            .contains("total(move quantity: Vec<u64>, mut price: u64)") &&
                            Files.readString(root.resolve("invoice.blood"))
                                .contains("total(move quantity, mut price)")
                    }
                    if (System.getenv("BLOOD_DEBUG_TEST") == "true") {
                        val compiler =
                            ProcessBuilder("blood", "check")
                                .directory(root.toFile())
                                .redirectErrorStream(true)
                                .start()
                        if (!compiler.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) {
                            compiler.destroyForcibly()
                            error("Checking the migrated package timed out")
                        }
                        check(compiler.exitValue() == 0) {
                            compiler.inputStream.bufferedReader().readText()
                        }
                    }
                }
                openFile("invoice.blood", singleProject(), waitForCodeAnalysis = false)
                ideFrame {
                    val invoice = codeEditorForFile("invoice.blood")
                    waitFor("Caller migrated", 20.seconds) {
                        invoice.text.contains("total(move quantity, mut price)")
                    }
                    if (System.getenv("BLOOD_DEBUG_TEST") == "true") {
                        driver.invokeAction("HideAllWindows", component = invoice.component)
                    }
                    driver.withContext(OnDispatcher.EDT) {
                        driver.cast(component, Window::class).setBounds(60, 55, 920, 540)
                        driver.cast(invoice.editor, BloodEditor::class).setFontSize(18)
                    }
                    invoice.setFocus()
                    invoice.moveCaretToOffset(invoice.text.indexOf("\npriv fn invoice"))
                    driver.invokeAction("EditorEnter", component = invoice.component)
                    waitFor("Documentation comment continues", 15.seconds) {
                        invoice.text.contains("invoice total.\n/// ")
                    }
                    capture("editing", component)
                }
                if (System.getenv("BLOOD_DEBUG_TEST") == "true") {
                    openFile("main.blood", singleProject(), waitForCodeAnalysis = false)
                    ideFrame {
                        val current = codeEditorForFile("main.blood")
                        current.setFocus()
                        current.moveCaretToOffset(current.text.indexOf("write_out") + 2)
                        driver.invokeAction(
                            "GotoDeclaration",
                            now = false,
                            component = current.component,
                        )
                        val library = codeEditorForFile("std.sys.Stdio.write_out.blood")
                        waitFor("Standard library definition", 20.seconds) {
                            library.text.contains("fn write_out(")
                        }
                    }
                }
                invokeAction("NewProject", now = false)
                newProjectDialog {
                    // Driver 262's point-click overload is unavailable in the 252 robot.
                    val generators = x("//div[@class='JBList']")
                    val item = generators.waitOneText("Blood")
                    driver.withContext(OnDispatcher.EDT) {
                        val list = driver.cast(generators.component, BloodGeneratorList::class)
                        val row = list.locationToIndex(item.point)
                        list.setSelectedIndex(row)
                        list.ensureIndexIsVisible(row)
                    }
                    val kind = comboBox { byAccessibleName("Blood project type") }
                    kind.shouldBe(present)
                    check(kind.getSelectedItem() == "Executable")
                    nameTextField.text = "invoices"
                    textField {
                        and(byAccessibleName("Location:"), byClass("ExtendableTextField"))
                    }
                        .text =
                        System.getProperty("java.io.tmpdir").let {
                            Path.of(it).root.resolve("Projects").toString()
                        }
                    capture("project", component)
                    val types = driver.cast(kind.component, BloodTemplateCombo::class)
                    driver.withContext(OnDispatcher.EDT) { types.setSelectedIndex(2) }
                    waitFor("Workspace manifest", 15.seconds) {
                        kind.getSelectedItem() == "Workspace"
                    }
                    capture("workspace", component)
                    closeDialog(driver.cast(component, Window::class), button("Cancel").component)
                }
            }
    }
}

@Remote("com.intellij.ide.ui.LafManager")
interface BloodThemes {
    fun getInstance(): BloodThemes

    fun setAutodetect(enabled: Boolean)

    fun getDefaultLightLaf(): BloodTheme

    fun setCurrentUIThemeLookAndFeel(theme: BloodTheme)

    fun updateUI()
}

@Remote("com.intellij.ide.ui.laf.UIThemeLookAndFeelInfo") interface BloodTheme

@Remote("com.intellij.openapi.project.DumbService")
interface BloodDumb {
    fun isDumb(): Boolean
}

@Remote("com.intellij.openapi.editor.impl.EditorImpl")
interface BloodEditor {
    fun setFontSize(size: Int)

    fun getContentComponent(): BloodEditorContent
}

@Remote("javax.swing.JComponent")
interface BloodEditorContent {
    fun isFocusOwner(): Boolean
}

@Remote("com.intellij.xdebugger.XDebuggerManager", plugin = "dev.jetplugins.blood")
interface BloodUiDebuggerManager {
    fun getBreakpointManager(): BloodBreakpoints

    fun getCurrentSession(): BloodUiDebugSession?

    fun getDebugSessions(): Array<BloodUiDebugSession>
}

@Remote("com.intellij.xdebugger.breakpoints.XBreakpointManager")
interface BloodBreakpoints {
    fun getAllBreakpoints(): Array<BloodBreakpoint>
}

@Remote("com.intellij.xdebugger.breakpoints.XBreakpoint")
interface BloodBreakpoint {
    fun getSourcePosition(): BloodUiSourcePosition?

    fun setCondition(expression: String)
}

@Remote("com.intellij.xdebugger.impl.XDebugSessionImpl")
interface BloodSessionImpl {
    fun getSessionTab(): BloodDebugTab
}

@Remote("com.intellij.xdebugger.impl.ui.XDebugSessionTab")
interface BloodDebugTab {
    fun getWatchesView(): BloodWatches
}

@Remote("com.intellij.xdebugger.impl.frame.XWatchesView")
interface BloodWatches {
    fun addWatchExpression(expression: BloodWatchExpression, index: Int, navigate: Boolean)
}

@Remote("com.intellij.xdebugger.impl.breakpoints.XExpressionImpl")
interface BloodExpressionFactory {
    fun fromText(text: String): BloodWatchExpression
}

@Remote("com.intellij.xdebugger.XExpression") interface BloodWatchExpression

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

@Remote("javax.swing.JTable")
interface BloodParameterTable {
    fun requestFocusInWindow(): Boolean

    fun isFocusOwner(): Boolean
}

@Remote("javax.swing.JList")
interface BloodGeneratorList {
    fun locationToIndex(point: java.awt.Point): Int

    fun setSelectedIndex(index: Int)

    fun ensureIndexIsVisible(index: Int)
}

@Remote("javax.swing.JComboBox")
interface BloodTemplateCombo {
    fun setSelectedIndex(index: Int)
}

@Remote("com.intellij.openapi.wm.ToolWindowManager")
interface BloodToolWindows {
    fun getInstance(project: Project): BloodToolWindows

    fun getToolWindow(id: String): BloodToolWindow
}

@Remote("com.intellij.openapi.wm.impl.ToolWindowImpl")
interface BloodToolWindow {
    fun stretchHeight(delta: Int)

    fun getDecorator(): com.intellij.driver.sdk.ui.remote.Component
}

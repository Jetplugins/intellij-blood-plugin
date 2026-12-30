package dev.jetplugins.blood

import com.intellij.execution.*
import com.intellij.execution.actions.*
import com.intellij.execution.configurations.*
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.lineMarker.*
import com.intellij.execution.process.*
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.ui.*
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.*
import com.intellij.psi.PsiElement
import com.intellij.ui.dsl.builder.*
import com.intellij.util.execution.ParametersListUtil
import com.redhat.devtools.lsp4ij.dap.configurations.*
import com.redhat.devtools.lsp4ij.dap.descriptors.*
import dev.jetplugins.blood.generated.BloodTypes as T
import java.io.File
import javax.swing.*
import org.jdom.Element

class RunType :
    ConfigurationTypeBase("BloodRun", "Blood", "Run Blood tools and programs", BloodFileType.icon) {
    init {
        addFactory(
            object : ConfigurationFactory(this) {
                override fun getId() = "BloodRun"

                override fun getOptionsClass() = DAPRunConfigurationOptions::class.java

                override fun createTemplateConfiguration(project: Project) =
                    BloodRun(project, this, "Blood")
            }
        )
    }
}

class BloodRun(project: Project, factory: ConfigurationFactory, name: String) :
    DAPRunConfiguration(project, factory, name) {
    var verb = "run"
    var args = ""
    var env = linkedMapOf<String, String>()

    init {
        serverId = "blood-debug"
        workingDirectory = project.basePath
    }

    override fun getConfigurationEditor() = RunEditor(project)

    override fun checkConfiguration() {
        if (!File(workingDirectory.orEmpty()).isDirectory)
            throw RuntimeConfigurationError("Choose a working directory")
        if (project.tools().binary().isBlank())
            throw RuntimeConfigurationError(
                "Select a compiler in Settings | Languages & Frameworks | Blood"
            )
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState? {
        Licensing.problem()?.let { throw ExecutionException(it) }
        if (executor.id != DefaultRunExecutor.EXECUTOR_ID) {
            if (verb != "run")
                throw ExecutionException("Choose the run command to debug a Blood executable")
            file =
                File(
                        PathManager.getSystemPath(),
                        "blood/debug/" +
                            project.locationHash +
                            if (SystemInfo.isWindows) ".exe" else ".bin",
                    )
                    .absolutePath
            serverId = "blood-debug"
            debugMode = com.redhat.devtools.lsp4ij.dap.DebugMode.LAUNCH
            options.launchConfiguration = com.google.gson.Gson().toJson(launch())
            return super.getState(executor, environment)
        }
        return object : CommandLineState(environment) {
            private val tests = verb == "test" && "--list" !in ParametersListUtil.parse(args)

            override fun execute(
                executor: Executor,
                runner: com.intellij.execution.runners.ProgramRunner<*>,
            ): ExecutionResult {
                if (verb == "terminal") {
                    if (!com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project))
                        throw ExecutionException("Trust this project before running terminal apps.")
                    val command =
                        project
                            .tools()
                            .command(
                                workingDirectory,
                                listOf("run") + ParametersListUtil.parse(args),
                            )
                            .withEnvironment(env)
                            .withEnvironment("TERM", "xterm-256color")
                    val process =
                        KillableProcessHandler(
                            PtyCommandLine(command)
                                .withConsoleMode(false)
                                .withInitialColumns(100)
                                .withInitialRows(32)
                        )
                    val terminal =
                        try {
                            terminalConsole(project, process).apply { attachToProcess(process) }
                        } catch (failure: Exception) {
                            process.destroyProcess()
                            throw failure
                        }
                    ProcessTerminatedListener.attach(process)
                    return DefaultExecutionResult(terminal, process)
                }
                if (!tests) return super.execute(executor, runner)
                val process = startProcess()
                val props = TestConsole(this@BloodRun, executor)
                val console =
                    com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
                        .createConsole(props)
                console.attachToProcess(process)
                val rerun = props.createRerunFailedTestsAction(console)
                rerun.setModel(console.resultsViewer)
                return DefaultExecutionResult(console, process).apply { setRestartActions(rerun) }
            }

            override fun startProcess(): ProcessHandler {
                val cmd =
                    project
                        .tools()
                        .command(
                            workingDirectory,
                            (if (tests) listOf("--json", "test") else listOf(verb)) +
                                ParametersListUtil.parse(args),
                        )
                        .withEnvironment(env)
                return (if (tests) TestProcess(cmd, project)
                    else KillableColoredProcessHandler(cmd))
                    .also {
                        ProcessTerminatedListener.attach(it)
                    }
            }
        }
    }

    fun launch(): MutableMap<String, Any> =
        mutableMapOf(
                "type" to "lldb",
                "name" to name,
                "request" to "launch",
                "program" to file.orEmpty(),
                "cwd" to workingDirectory.orEmpty(),
                "args" to ParametersListUtil.parse(args).dropWhile { it != "--" }.drop(1),
                "env" to env,
            )
            .apply {
                if (project.tools().summaries) {
                    val script = SummaryScript.path.replace("\\", "/").replace("\"", "\\\"")
                    put("initCommands", listOf("command script import \"$script\""))
                }
                val directory = File(workingDirectory.orEmpty())
                if (directory.absolutePath != directory.canonicalPath) {
                    // The compiler records real paths in DWARF. Editors may use a symlinked root.
                    put(
                        "sourceMap",
                        listOf(listOf(directory.canonicalPath, directory.absolutePath)),
                    )
                }
            }

    override fun readExternal(element: Element) {
        super.readExternal(element)
        verb = element.getAttributeValue("verb") ?: "run"
        args = element.getAttributeValue("args").orEmpty()
        env =
            element.getChildren("bloodEnv").associateTo(linkedMapOf()) {
                it.getAttributeValue("key") to it.getAttributeValue("value")
            }
        serverId = "blood-debug"
    }

    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        element.setAttribute("verb", verb).setAttribute("args", args)
        for ((k, v) in env) element.addContent(
            Element("bloodEnv").setAttribute("key", k).setAttribute("value", v)
        )
    }
}

class RunEditor(project: Project) : SettingsEditor<BloodRun>() {
    private val command =
        JComboBox(
            arrayOf(
                "run",
                "test",
                "check",
                "build",
                "bench",
                "profile",
                "terminal",
                "lint",
                "pkg",
                "map",
                "show",
                "new",
                "toolchain",
            )
        )
    private val args = JTextField()
    private val cwd = com.intellij.openapi.ui.TextFieldWithBrowseButton()

    init {
        command.accessibleContext.accessibleName = "Blood command"
        args.accessibleContext.accessibleName = "Command arguments"
        args.accessibleContext.accessibleDescription =
            "For run, use two hyphens before program arguments"
        cwd.textField.accessibleContext.accessibleName = "Working directory"
        cwd.addBrowseFolderListener(
            project,
            com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
                .createSingleFolderDescriptor(),
        )
    }

    private val env = environmentEditor(project)

    override fun createEditor() = panel {
        row("Command:") { cell(command) }
        row("Arguments:") { cell(args).align(AlignX.FILL) }
            .rowComment("For run, separate program arguments with --")
        row("Working directory:") { cell(cwd).align(AlignX.FILL) }
        row { cell(env).align(AlignX.FILL) }
    }

    override fun resetEditorFrom(s: BloodRun) {
        command.selectedItem = s.verb
        args.text = s.args
        cwd.text = s.workingDirectory.orEmpty()
        env.envs = s.env
    }

    override fun applyEditorTo(s: BloodRun) {
        s.verb = command.selectedItem.toString()
        s.args = args.text
        s.workingDirectory = cwd.text
        s.env = LinkedHashMap(env.envs)
    }
}

class Producer : LazyRunConfigurationProducer<BloodRun>() {
    override fun getConfigurationFactory() = RunType().configurationFactories.single()

    private fun testName(element: PsiElement) =
        generateSequence(element) { it.parent }.firstNotNullOfOrNull { it.bloodTestName() }

    private fun bench(element: PsiElement) =
        generateSequence(element) { it.parent }
            .filterIsInstance<NameNode>()
            .firstOrNull { it.kind == "fn" && it.name.startsWith("bench_") }
            ?.name

    private fun verb(element: PsiElement) =
        if (bench(element) != null) "bench"
        else if (
            generateSequence(element) { it.parent }.any { it.node?.elementType == T.TEST_CASE }
        )
            "test"
        else "run"

    override fun setupConfigurationFromContext(
        configuration: BloodRun,
        context: ConfigurationContext,
        sourceElement: Ref<PsiElement>,
    ): Boolean {
        val element = context.psiLocation ?: return false
        val file = (element.containingFile as? BloodFile)?.virtualFile ?: return false
        val testName = testName(element)
        if (testName != null)
            configuration.args = ParametersListUtil.join(testFilters(listOf(testName)))
        bench(element)?.let { configuration.args = "-k " + it }
        configuration.verb = verb(element)
        configuration.workingDirectory =
            generateSequence(file.parent) { it.parent }
                .firstOrNull { it.findChild("package.blood") != null }
                ?.path ?: file.parent.path
        configuration.name = "Blood " + configuration.verb + " · " + (testName ?: file.parent.name)
        sourceElement.set(element)
        return true
    }

    override fun isConfigurationFromContext(
        configuration: BloodRun,
        context: ConfigurationContext,
    ): Boolean {
        val e = context.psiLocation ?: return false
        return e.containingFile is BloodFile &&
            configuration.verb == verb(e) &&
            configuration.workingDirectory ==
                (e.containingFile.virtualFile?.manifest()?.parent
                        ?: e.containingFile.virtualFile?.parent)
                    ?.path &&
            configuration.args ==
                (testName(e)?.let { ParametersListUtil.join(testFilters(listOf(it))) }
                    ?: bench(e)?.let { "-k " + it }
                    ?: "")
    }
}

class Gutter : RunLineMarkerContributor() {
    override fun getInfo(element: PsiElement): Info? {
        if (
            element.node.elementType !in setOf(T.TEST, T.PROP) &&
                !((element.text == "main" || element.text.startsWith("bench_")) &&
                    element.firstChild == null &&
                    (element.parent as? NameNode)?.kind == "fn")
        )
            return null
        val name = element.parent?.bloodTestName()
        val state = name?.let { getTestStateIcon(testUrl(it), element.project, false) }
        return Info(state ?: AllIcons.Actions.Execute, ExecutorAction.getActions(0)) {
            if (name == null) "Run Blood program" else "Run $name"
        }
    }
}

class DebugFactory : DebugAdapterDescriptorFactory() {
    override fun canRun(executorId: String) = executorId == "Debug" || executorId == "Run"

    override fun isDebuggableFile(file: com.intellij.openapi.vfs.VirtualFile, project: Project) =
        file.fileType == BloodFileType

    override fun createDebugAdapterDescriptor(
        options: RunConfigurationOptions,
        environment: ExecutionEnvironment,
    ): DebugAdapterDescriptor =
        object : DebugAdapterDescriptor(options, environment, serverDefinition) {
            init {
                setVariableSupport(Renderers())
            }

            override fun getFileType() = BloodFileType

            override fun isDebuggableFile(
                file: com.intellij.openapi.vfs.VirtualFile,
                project: Project,
            ) = file.fileType == BloodFileType

            private fun config() =
                environment.runProfile as? BloodRun
                    ?: throw ExecutionException("Select a Blood run configuration")

            override fun getDapParameters() = config().launch()

            override fun startServer(): ProcessHandler {
                val c = config()
                val s = environment.project.tools()
                val path = File(c.file!!)
                path.parentFile.mkdirs()
                val build =
                    s.command(
                        c.workingDirectory,
                        listOf("build", "--dev", "--symbols", "-o", path.path) +
                            ParametersListUtil.parse(c.args).takeWhile { it != "--" },
                    )
                val result = CapturingProcessHandler(build).runProcess(120000)
                if (result.isTimeout || result.exitCode != 0)
                    throw ExecutionException(
                        "Blood debug build failed\n" + result.stderr + result.stdout
                    )
                val adapter =
                    s.adapter.ifBlank { if (SystemInfo.isMac) "/usr/bin/xcrun" else "lldb-dap" }
                val command = GeneralCommandLine(adapter)
                if (adapter == "/usr/bin/xcrun") command.addParameter("lldb-dap")
                return startServer(command)
            }
        }
}

class BloodRunner : com.intellij.execution.runners.GenericProgramRunner<RunnerSettings>() {
    override fun doExecute(
        state: RunProfileState,
        environment: ExecutionEnvironment,
    ): RunContentDescriptor? {
        com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments()
        return state.execute(environment.executor, this)?.let {
            ExecutionUiService.getInstance().showRunContent(it, environment)
        }
    }

    override fun getRunnerId() = "BloodRunner"

    override fun canRun(executorId: String, profile: RunProfile) =
        executorId == DefaultRunExecutor.EXECUTOR_ID && profile is BloodRun
}

/** Load only the bundled script, never Python from a project directory. */
private object SummaryScript {
    val path by lazy {
        val script = java.nio.file.Files.createTempFile("blood_values_", ".py")
        script.toFile().deleteOnExit()
        requireNotNull(javaClass.getResourceAsStream("/blood_lldb.py")).use {
            java.nio.file.Files.write(script, it.readBytes())
        }
        script.toAbsolutePath().toString()
    }
}

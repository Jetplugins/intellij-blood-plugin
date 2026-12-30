package dev.jetplugins.blood

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.EditorNotificationProvider
import com.intellij.ui.EditorNotifications
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.*
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.ui.JBUI
import com.redhat.devtools.lsp4ij.*
import com.redhat.devtools.lsp4ij.server.*
import java.io.File
import java.util.function.Function
import javax.swing.JComponent

internal class ServerAttempt(val binary: String, val arguments: String) {
    private val errors = StringBuilder()
    @Volatile
    var failure: String? = null
        private set

    @Volatile var stopped = false

    @Synchronized
    fun append(text: String) {
        val limit = 8192
        errors.append(text.takeLast(limit))
        if (errors.length > limit) errors.delete(0, errors.length - limit)
    }

    @Synchronized
    fun fail(reason: String): Boolean {
        if (stopped || failure != null) return false
        failure = reason.take(1024)
        return true
    }

    @Synchronized
    fun report(nix: Boolean): String = buildString {
        appendLine(failure ?: if (stopped) "Server stopped." else "No startup failure recorded.")
        appendLine()
        appendLine("Executable: " + binary.ifBlank { "No Blood installation detected" })
        appendLine("Command: blood lsp")
        if (failure != null && nix) {
            appendLine()
            appendLine(
                "On NixOS, use a Blood build or executable wrapper that works in the IDE environment. A downloaded Linux binary may require a different dynamic loader."
            )
        }
        if (errors.isNotBlank()) {
            appendLine()
            appendLine("Recent server error output")
            append(errors.toString().trimEnd())
        }
    }
}

// Keep failed launches local to the project and session. Late events from a previous
// process must never block its replacement or change the user's saved preference.
@Service(Service.Level.PROJECT)
internal class ServerSession(private val project: Project) {
    @Volatile
    var last: ServerAttempt? = null
        private set

    fun blocked(binary: String, arguments: String): Boolean {
        val run = last ?: return false
        return run.failure != null && run.binary == binary && run.arguments == arguments
    }

    @Synchronized
    fun begin(attempt: ServerAttempt) {
        if (blocked(attempt.binary, attempt.arguments))
            throw CannotStartProcessException(
                "Blood startup paused. Open Blood settings → Show Log."
            )
        last = attempt
    }

    fun fail(attempt: ServerAttempt, reason: String): Boolean {
        if (attempt !== last || !attempt.fail(reason)) return false
        refresh()
        return true
    }

    fun reset() {
        last = null
        refresh()
    }

    private fun refresh() {
        ApplicationManager.getApplication().invokeLater {
            if (!project.isDisposed)
                EditorNotifications.getInstance(project).updateAllNotifications()
        }
    }
}

private fun canRun(project: Project) =
    project.basePath?.let { File(it).isDirectory } == true &&
        TrustedProjects.isProjectTrusted(project)

class BloodServer : LanguageServerFactory, LanguageServerEnablementSupport {
    override fun isEnabled(project: Project): Boolean {
        if (project.isDisposed || !project.tools().server) return false
        val settings = project.tools()
        val binary = settings.binary()
        return binary.isNotBlank() &&
            !project.service<ServerSession>().blocked(binary, settings.serverArgs) &&
            canRun(project)
    }

    override fun setEnabled(enabled: Boolean, project: Project) {
        project.tools().server = enabled
        project.service<ServerSession>().reset()
    }

    override fun createConnectionProvider(project: Project): StreamConnectionProvider =
        BloodConnection(project)
}

internal class BloodConnection(private val project: Project) : OSProcessStreamConnectionProvider() {
    private val session = project.service<ServerSession>()
    private val attempt = ServerAttempt(project.tools().binary(), project.tools().serverArgs)
    private val listeners = mutableListOf<LanguageServerLogErrorHandler>()

    init {
        setCommandLine(
            project
                .tools()
                .command(
                    project.basePath,
                    listOf("lsp") + ParametersListUtil.parse(attempt.arguments),
                    attempt.binary,
                )
        )
        super.addLogErrorHandler { attempt.append(it) }
        super.addUnexpectedServerStopHandler {
            val code = processHandler?.exitCode
            failed("Blood exited unexpectedly" + (code?.let { " (exit code $it)." } ?: "."))
        }
    }

    override fun addLogErrorHandler(handler: LanguageServerLogErrorHandler) {
        listeners.add(handler)
        super.addLogErrorHandler(handler)
    }

    private fun failed(reason: String) {
        if (session.fail(attempt, reason)) {
            // LSP4IJ otherwise has no process output for an exec failure.
            listeners.forEach {
                it.logError("$reason\nOpen Blood settings → Show Log for details.")
            }
        }
    }

    override fun start() {
        if (project.isDisposed || !project.tools().server || !canRun(project))
            throw CannotStartProcessException("Blood language server unavailable.")
        session.begin(attempt)
        val file = File(attempt.binary)
        try {
            if (!file.isFile) throw CannotStartProcessException("Blood executable not found.")
            if (!file.canExecute())
                throw CannotStartProcessException("Blood executable lacks execute permission.")
            super.start()
        } catch (error: CannotStartProcessException) {
            val cause = generateSequence<Throwable>(error) { it.cause }.last()
            failed(cause.message ?: "Could not launch Blood.")
            throw CannotStartProcessException(
                "Could not launch Blood. Open Blood settings → Show Log for details."
            )
        }
    }

    override fun ensureIsAlive() {
        try {
            super.ensureIsAlive()
        } catch (error: CannotStartProcessException) {
            failed("Blood stopped during startup.")
            throw error
        }
    }

    override fun stop() {
        attempt.stopped = true
        super.stop()
    }
}

internal fun restartServer(project: Project) {
    project.tools().discovery.invalidate()
    project.service<ServerSession>().reset()
    val manager = LanguageServerManager.getInstance(project)
    manager.stop("blood-lsp", LanguageServerManager.StopOptions().setWillDisable(false))
    if (BloodServer().isEnabled(project))
        manager.start("blood-lsp", LanguageServerManager.StartOptions().setForceRestart(true))
}

internal fun showServerLog(project: Project) {
    val settings = project.tools()
    val run = project.service<ServerSession>().last
    val report =
        run?.report(nixOS)
            ?: buildString {
                appendLine(
                    "Executable: " + settings.binary().ifBlank { "No Blood installation detected" }
                )
                appendLine()
                append(
                    when {
                        !settings.server -> "The language server is disabled."
                        !TrustedProjects.isProjectTrusted(project) ->
                            "The language server requires a trusted project."
                        settings.binary().isBlank() ->
                            "Choose a working Blood executable in Blood settings."
                        else -> "No Blood language server launch recorded in this session."
                    }
                )
            }
    object : DialogWrapper(project) {
            init {
                title = "Blood Language Server Log"
                setOKButtonText("Close")
                init()
            }

            override fun createActions(): Array<javax.swing.Action> = arrayOf(okAction)

            override fun createCenterPanel() = panel {
                if (run?.failure != null) {
                    row { label("Automatic startup paused").bold() }
                    row {
                        text(
                            "Check the Blood executable in Settings, then choose Retry in the editor."
                        )
                    }
                }
                row {
                    val details =
                        JBTextArea(report, 13, 68).apply {
                            accessibleContext.accessibleName = "Blood language server log"
                            isEditable = false
                            lineWrap = true
                            wrapStyleWord = true
                            border = JBUI.Borders.empty(8, 10)
                            caretPosition = 0
                        }
                    cell(JBScrollPane(details)).align(Align.FILL).resizableColumn()
                }
                    .resizableRow()
            }
        }
        .show()
}

class ServerProblemPanel : EditorNotificationProvider, DumbAware {
    override fun collectNotificationData(
        project: Project,
        file: VirtualFile,
    ): Function<in FileEditor, out JComponent>? {
        if (file.fileType != BloodFileType || !project.tools().server) return null
        val session = project.service<ServerSession>()
        val run = session.last ?: return null
        if (run.failure == null) return null
        return Function { editor ->
            EditorNotificationPanel(editor, EditorNotificationPanel.Status.Warning).apply {
                text = "Blood server paused"
                createActionLabel("Show Log") {
                    ApplicationManager.getApplication().invokeLater {
                        if (!project.isDisposed) showServerLog(project)
                    }
                }
                createActionLabel("Settings") {
                    ShowSettingsUtil.getInstance()
                        .showSettingsDialog(project, Toolchains::class.java)
                }
                createActionLabel("Retry") {
                    if (session.last === run) restartServer(project)
                }
            }
        }
    }
}

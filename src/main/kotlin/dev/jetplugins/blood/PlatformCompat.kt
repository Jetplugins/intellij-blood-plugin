package dev.jetplugins.blood

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.execution.configuration.EnvironmentVariablesComponent
import com.intellij.execution.process.ProcessHandler
import com.intellij.openapi.project.Project
import com.intellij.terminal.TerminalExecutionConsole

// Compile against 252. Only fall back when the newer public API is absent, never when it fails.
internal fun restartBenchmarkHints(project: Project) {
    val daemon = DaemonCodeAnalyzer.getInstance(project)
    val type = DaemonCodeAnalyzer::class.java
    val restart =
        try {
            type.getMethod("restart", Any::class.java)
        } catch (_: NoSuchMethodException) {
            type.getMethod("restart").invoke(daemon)
            return
        }
    restart.invoke(daemon, "Blood benchmark comparison changed")
}

internal fun environmentEditor(project: Project): EnvironmentVariablesComponent {
    val type = EnvironmentVariablesComponent::class.java
    val constructor =
        try {
            type.getConstructor(Project::class.java)
        } catch (_: NoSuchMethodException) {
            return type.getConstructor().newInstance()
        }
    return constructor.newInstance(project)
}

internal fun terminalConsole(project: Project, process: ProcessHandler): TerminalExecutionConsole {
    val type = TerminalExecutionConsole::class.java
    val builderType =
        try {
            type.classLoader.loadClass("com.intellij.terminal.TerminalExecutionConsoleBuilder")
        } catch (_: ClassNotFoundException) {
            return type
                .getConstructor(Project::class.java, ProcessHandler::class.java)
                .newInstance(project, process)
        }
    val builder = builderType.getConstructor(Project::class.java).newInstance(project)
    return builderType.getMethod("build").invoke(builder) as TerminalExecutionConsole
}

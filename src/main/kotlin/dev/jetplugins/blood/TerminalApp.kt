package dev.jetplugins.blood

import com.intellij.execution.*
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.executors.DefaultRunExecutor

internal fun BloodContext.terminal() {
    val type = ConfigurationTypeUtil.findConfigurationType(RunType::class.java)
    val entry =
        RunManager.getInstance(project)
            .createConfiguration("Terminal · " + root.name, type.configurationFactories.first())
    (entry.configuration as BloodRun).apply {
        verb = "terminal"
        workingDirectory = root.path
    }
    ProgramRunnerUtil.executeConfiguration(entry, DefaultRunExecutor.getRunExecutorInstance())
}

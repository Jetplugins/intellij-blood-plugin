package dev.jetplugins.blood

import com.intellij.execution.process.NopProcessHandler
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class ExecutionCompatTest : BasePlatformTestCase() {
    fun testRunEditorPreservesEnvironment() {
        val factory = RunType().configurationFactories.single()
        val source = BloodRun(project, factory, "main")
        source.env = linkedMapOf("BLOOD_MODE" to "one two", "BLOOD_ARG" to "a=b")
        val target = BloodRun(project, factory, "copy")
        val editor = source.configurationEditor
        try {
            editor.component
            editor.resetFrom(source)
            editor.applyTo(target)
            assertEquals(source.env, target.env)
        } finally {
            Disposer.dispose(editor)
        }
    }

    fun testTerminalCanAttachToProcess() {
        val process = NopProcessHandler()
        val terminal = terminalConsole(project, process)
        try {
            terminal.attachToProcess(process)
            process.startNotify()
            assertTrue(process.isStartNotified)
        } finally {
            process.destroyProcess()
            Disposer.dispose(terminal)
        }
    }
}

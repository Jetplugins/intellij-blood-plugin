package dev.jetplugins.blood

import com.google.gson.JsonParser
import com.intellij.execution.*
import com.intellij.execution.configurations.*
import com.intellij.execution.process.*
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.testframework.sm.runner.*
import com.intellij.execution.ui.ConsoleView
import com.intellij.openapi.util.Key
import com.intellij.util.execution.ParametersListUtil

/** Convert the CLI's final JSON report to escaped test events. */
object TestReport {
    private fun escape(s: String) =
        s.replace("|", "||")
            .replace("'", "|'")
            .replace("\n", "|n")
            .replace("\r", "|r")
            .replace("[", "|[")
            .replace("]", "|]")

    private fun comparison(detail: String): String {
        val lines = detail.trimEnd().lines()
        if (lines.size != 2 || !lines.first().startsWith("blood failure: assert failed")) return ""
        val values = lines.last().split(" != ")
        if (values.size != 2 || values.any { it.isBlank() }) return ""
        return " type='comparisonFailure' actual='" +
            escape(values[0]) +
            "' expected='" +
            escape(values[1]) +
            "'"
    }

    fun messages(json: String): List<String> {
        val root = JsonParser.parseString(json).asJsonObject
        val choices = root.getAsJsonArray("choices") ?: return emptyList()
        return buildList {
            for (item in choices) {
                val test = item.asJsonObject
                val name = "name='" + escape(test["name"].asString) + "'"
                val obs = test["observation"]?.takeIf { it.isJsonObject }?.asJsonObject
                fun event(kind: String, attrs: String = "") {
                    add("##teamcity[$kind $name$attrs]\n")
                }
                event(
                    "testStarted",
                    " locationHint='" + escape(testUrl(test["name"].asString)) + "'",
                )
                if (obs != null && obs.field("original").startsWith("bt1_")) {
                    val details =
                        "Seed " +
                            obs.field("seed") +
                            " · " +
                            obs.field("probes") +
                            " shrink probes\nOriginal " +
                            obs.field("original") +
                            "\n" +
                            DEBUG_CASE +
                            obs.field("reduced") +
                            "\n" +
                            obs.field("rerun") +
                            "\nTools → Blood → Property Tests and Replay\n"
                    event("testStdOut", " out='" + escape(details) + "'")
                }
                val stop = obs?.field("stop")
                val detail = obs?.field("detail").orEmpty()
                for (key in listOf("stdout", "stderr")) {
                    val output = obs?.field(key).orEmpty()
                    if (output.isNotEmpty())
                        event(
                            if (key == "stdout") "testStdOut" else "testStdErr",
                            " out='" + escape(output) + "'",
                        )
                }
                when {
                    test["cached"]?.asBoolean == true || stop == "Complete" -> Unit
                    stop == "Skipped" || root["listing"]?.asBoolean == true -> event("testIgnored")
                    else ->
                        event(
                            "testFailed",
                            " message='" +
                                escape(detail.ifBlank { stop ?: "No result" }) +
                                "'" +
                                comparison(detail),
                        )
                }
                event("testFinished")
            }
        }
    }
}

class TestProcess(
    private val command: GeneralCommandLine,
    private val owner: com.intellij.openapi.project.Project,
) : OSProcessHandler(command) {
    private val output = StringBuffer()

    override fun notifyTextAvailable(text: String, outputType: Key<*>) {
        if (outputType == ProcessOutputTypes.STDOUT) output.append(text)
        else super.notifyTextAvailable(text, outputType)
    }

    override fun notifyProcessTerminated(exitCode: Int) {
        try {
            val raw = output.toString()
            val messages =
                try {
                    val cases =
                        repros(
                            JsonParser.parseString(raw).asJsonObject,
                            command.workDirectory?.path ?: owner.basePath.orEmpty(),
                        )
                    if (cases.isNotEmpty()) owner.putUserData(recorded, cases)
                    TestReport.messages(raw)
                } catch (_: com.google.gson.JsonParseException) {
                    emptyList()
                } catch (_: IllegalStateException) {
                    emptyList()
                }
            if (messages.isEmpty()) super.notifyTextAvailable(raw, ProcessOutputTypes.STDERR)
            else
                for (message in messages) super.notifyTextAvailable(
                    message,
                    ProcessOutputTypes.STDOUT,
                )
        } finally {
            super.notifyProcessTerminated(exitCode)
        }
    }
}

internal fun testFilters(names: List<String>): List<String> {
    require(names.isNotEmpty()) { "Select a Blood test to run" }
    return listOf("--exact") + names.distinct().flatMap { listOf("-k", it) }
}

class TestConsole(private val config: BloodRun, executor: Executor) :
    SMTRunnerConsoleProperties(config, "Blood", executor) {
    init {
        addStackTraceFilter(replayFilter(config.project))
    }

    override fun getTestLocator(): SMTestLocator = BloodTestLocator

    override fun createRerunFailedTestsAction(
        consoleView: ConsoleView
    ): AbstractRerunFailedTestsAction =
        object : AbstractRerunFailedTestsAction(consoleView) {
                override fun getRunProfile(environment: ExecutionEnvironment): MyRunProfile {
                    val failed = getFailedTests(config.project).mapNotNull { it.name }.distinct()
                    val copy = config.clone() as BloodRun
                    copy.args = ParametersListUtil.join(testFilters(failed))
                    return object : MyRunProfile(copy) {
                        override fun getState(
                            executor: Executor,
                            environment: ExecutionEnvironment,
                        ) = copy.getState(executor, environment)

                        override fun getModules() = emptyArray<com.intellij.openapi.module.Module>()
                    }
                }
            }
            .apply { init(this@TestConsole) }
}

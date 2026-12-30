package dev.jetplugins.blood

import com.google.gson.*
import com.intellij.openapi.util.Key
import java.io.File

internal data class Repro(
    val test: String,
    val original: String,
    val reduced: String,
    val seed: String,
    val probes: String,
    val cwd: String,
    val steps: List<String> = emptyList(),
) {
    override fun toString() = "$test    ·    seed $seed    ·    $probes shrink probes"
}

internal val recorded = Key.create<List<Repro>>("blood.failures")

internal fun repros(report: JsonObject, cwd: String) =
    report.rows("choices").mapNotNull { test ->
        val o =
            test.get("observation")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: return@mapNotNull null
        val original =
            o.field("original").takeIf { it.startsWith("bt1_") } ?: return@mapNotNull null
        Repro(
            test.field("name"),
            original,
            o.field("reduced").takeIf { it.startsWith("bt1_") } ?: original,
            o.field("seed"),
            o.field("probes"),
            cwd,
            o.get("shrinks")
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
                ?.mapNotNull {
                    when {
                        it.isJsonPrimitive -> it.asString
                        it.isJsonObject -> it.asJsonObject.field("token")
                        else -> null
                    }?.takeIf { token -> token.startsWith("bt1_") }
                }
                .orEmpty(),
        )
    }

internal fun formatTrace(data: JsonObject) =
    data.rows("choices").joinToString("\n\n") { t ->
        val o =
            t.get("observation")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: return@joinToString t.field("refusal")
        buildString {
            appendLine(t.field("name") + "    " + o.field("stop"))
            appendLine(o.field("detail"))
            for (k in listOf("seed", "original", "reduced", "probes", "events")) if (
                o.field(k).isNotBlank()
            )
                appendLine("$k    " + o.field(k))
            for (fr in o.rows("frames")) {
                appendLine("\n" + fr.field("symbol"))
                for (v in fr.rows("locals")) appendLine(
                    "    " + v.field("name") + " = " + v.field("value")
                )
            }
            for (event in o.rows("history")) appendLine(
                "${event.field("step")}\t${event.field("symbol")}\t${event.get("kind")}\t${event.get("span")?.takeUnless{it.isJsonNull}?:""}"
            )
        }
    }

internal fun BloodContext.propertyRuns() {
    val actions =
        listOf(
            "Replay reduced case",
            "Replay original case",
            "Trace reduced case",
            "Save reproduction command",
            "Run seed",
            "Run trials",
            "Fuzz for seconds",
            "Replay saved token",
            "Copy replay command",
            "Compare original and reduced",
            "Create regression in active file",
        )
    choose("Property Tests", actions) { op ->
        val i = actions.indexOf(op)
        fun execute(args: List<String>, dir: File) {
            cli(listOf("--json", "test", "--engine", "vm") + args, dir, acceptFailure = true) { raw
                ->
                val report = JsonParser.parseString(raw).asJsonObject
                val failures = repros(report, dir.path)
                if (failures.isNotEmpty()) project.putUserData(recorded, failures)
                show("Property results.txt", formatTrace(report).ifBlank { raw })
            }
        }
        when (i) {
            in 0..3,
            in 8..10 ->
                choose("Recorded Failures", project.getUserData(recorded).orEmpty()) { r ->
                    val token = if (i == 1) r.original else r.reduced
                    require(token.startsWith("bt1_") && token.none { it.isISOControl() })
                    if (i == 9) compareDraws(r)
                    else if (i == 10) {
                        require(root.canonicalFile == File(r.cwd).canonicalFile) {
                            "Open the package containing this property."
                        }
                        val test =
                            requireNotNull(
                                sourceFile().children.singleOrNull { it.bloodTestName() == r.test }
                            ) {
                                "Open the source file containing " + r.test
                            }
                        val (at, body) = regression(text, test.textRange.startOffset, r)
                        edit("Create regression test", at until at, body)
                    } else if (i == 8) {
                        require(token.matches(Regex("""bt1_[a-zA-Z0-9_. -]+"""))) {
                            "Use Replay directly for names containing shell punctuation."
                        }
                        val line =
                            com.intellij.util.execution.ParametersListUtil.join(
                                listOf("blood", "test", "--replay", token, "--engine", "vm")
                            )
                        com.intellij.openapi.ide.CopyPasteManager.getInstance()
                            .setContents(java.awt.datatransfer.StringSelection(line))
                    } else if (i == 3) {
                        val config = com.intellij.execution.RunManager.getInstance(project)
                        val entry =
                            config.createConfiguration(
                                "Replay " + r.test + " " + (config.allSettings.size + 1),
                                com.intellij.execution.configurations.ConfigurationTypeUtil
                                    .findConfigurationType(RunType::class.java)
                                    .configurationFactories
                                    .first(),
                            )
                        (entry.configuration as BloodRun).apply {
                            workingDirectory = r.cwd
                            verb = "test"
                            args =
                                com.intellij.util.execution.ParametersListUtil.join(
                                    listOf("--engine", "vm", "--replay", token)
                                )
                        }
                        config.addConfiguration(entry)
                        config.selectedConfiguration = entry
                    } else
                        execute(
                            (if (i == 2) listOf("--trace") else emptyList()) +
                                listOf("--replay", token),
                            File(r.cwd),
                        )
                }
            7 ->
                ask("Replay token")?.let {
                    require(it.startsWith("bt1_"))
                    execute(listOf("--replay", it), root)
                }
            else -> {
                val filter = ask("Test name filter", word) ?: return@choose
                val count = ask(op, if (i == 4) "0" else "10") ?: return@choose
                require(count.toULongOrNull() != null && (i == 4 || count.toLong() in 1..1000000)) {
                    "Enter a valid count or seed"
                }
                execute(
                    listOf(
                        "-k",
                        filter,
                        listOf("--seed", "--trials", "--fuzz")[i - 4],
                        count + if (i == 6) "s" else "",
                    ),
                    root,
                )
            }
        }
    }
}

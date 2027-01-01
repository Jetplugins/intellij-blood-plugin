package dev.jetplugins.blood

internal enum class TestScenario(val label: String) {
    VALUE("Expected result"),
    REPEAT("Repeat the operation"),
    MISSING("Missing input file"),
    DISK("Simulate a failed write"),
    RECOVER("Retry after a failed write");

    override fun toString() = label
}

internal fun serviceTest(
    name: String,
    args: String,
    expected: String,
    effects: Map<String, List<String>>,
    scenario: TestScenario,
    logSimulation: Boolean = false,
): String {
    val needs = effects["needs"].orEmpty()
    val disk = scenario == TestScenario.DISK || scenario == TestScenario.RECOVER
    val providers = testProviders(needs, disk, logSimulation)
    require(needs.isEmpty() || providers.isNotEmpty()) {
        "Choose explicit providers for " + needs.joinToString() + " before generating this test."
    }
    val call = "$name($args)"
    val success =
        "assert " + call + (if (effects["fails"].isNullOrEmpty()) "" else "?") + " == " + expected
    val failure = "let result = try $call\nassert result is .Err"
    val checks =
        when (scenario) {
            TestScenario.VALUE -> success
            TestScenario.REPEAT -> "$success\n$success"
            TestScenario.MISSING -> failure
            TestScenario.DISK,
            TestScenario.RECOVER ->
                "std.sim.Disk.faults(.{ eio_at: 1, space: 0 })\n" +
                    failure +
                    if (scenario == TestScenario.DISK) ""
                    else "\nstd.sim.Disk.faults(.{ eio_at: 0, space: 0 })\n" + success
        }
    val body =
        if (providers.isEmpty()) checks
        else
            "provide { " +
                providers.joinToString() +
                " } {\n" +
                checks.prependIndent("    ") +
                "\n}"
    return "\ntest \"$name · " + scenario.label + "\" {\n" + body.prependIndent("    ") + "\n}\n"
}

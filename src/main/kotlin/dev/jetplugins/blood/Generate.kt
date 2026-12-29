package dev.jetplugins.blood

internal fun serviceLayer(name: String, body: String, layer: String): String {
    require(valid(layer))
    val operations =
        Regex("""(?m)^\s*(?:pub\s+)?(fn\s+(\w+)\s*\([^)\n]*\)[^{}\n]*?(?:fails\s*\{[^}]*})?)\s*$""")
            .findAll(body)
            .toList()
    require(operations.isNotEmpty()) { "Select a service containing single-line operations." }
    return "layer $layer: $name {\n" +
        operations.joinToString("\n") { op ->
            "    " +
                op.groupValues[1].trim() +
                " {\n        // TODO implement " +
                op.groupValues[2] +
                "\n    }"
        } +
        "\n}"
}

internal fun enumMatch(name: String, source: String, expression: String): String {
    val members =
        source
            .replace(Regex("""\([^()]*\)"""), "(_)")
            .split(Regex("""[,\n]"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    require(members.isNotEmpty() && members.all { it.matches(Regex("""\w+(?:\(_\))?""")) }) {
        "Select a simple enum with unit or single payload variants."
    }
    return "match $expression {\n" + members.joinToString("\n") { "    $name.$it => {}" } + "\n}"
}

internal fun BloodContext.generate() {
    val options =
        listOf(
            "Derive implementation",
            "Match enum",
            "Service layer",
            "Function test",
            "Headless UI interaction test",
        )
    val psi = sourceFile()
    val start = offset
    val raw = text
    fun insert(at: Int, body: String) {
        require(text == raw) { "Source changed. Generate again." }
        edit("Generate Blood code", at until at, body)
    }
    choose("Generate", options) { choice ->
        when (options.indexOf(choice)) {
            0 -> {
                val types =
                    Regex("""(?m)^[ \t]*(?:(?:pub|priv)\s+)?(?:struct|enum|service)\s+(\w+)""")
                        .findAll(uiCode(raw))
                        .toList()
                choose("Type", types.map { it.groupValues[1] }) { type ->
                    choose(
                        "Derive",
                        listOf(
                            "Copy",
                            "Clone",
                            "Eq",
                            "Show",
                            "std.Json",
                            "std.SoA",
                            "cli.Command",
                            "http.Api",
                            "verify.Statechart",
                        ),
                    ) { d ->
                        insert(
                            types.single { it.groupValues[1] == type }.range.first,
                            "@derive($d)\n",
                        )
                    }
                }
            }
            1,
            2 -> {
                val kind = if (choice == "Match enum") "enum" else "service"
                val declarations =
                    Regex("""\b$kind\s+(\w+)\s*\{((?:[^{}]|\{[^{}]*})*)}""")
                        .findAll(uiCode(raw))
                        .associate { it.groupValues[1] to it.groupValues[2] }
                choose("Select $kind", declarations.keys.toList()) { name ->
                    val body = declarations.getValue(name)
                    if (kind == "enum")
                        ask("Match expression", word)?.let {
                            insert(start, enumMatch(name, body, it))
                        }
                    else
                        ask("Layer name", name + "Live")?.let {
                            insert(raw.length, "\n" + serviceLayer(name, body, it) + "\n")
                        }
                }
            }
            3 -> {
                val names =
                    psi.names().filter { it.kind == "fn" && it.body() != null }.map { it.text }
                choose("Test function", names) { name ->
                    ask("Arguments to $name")?.let { args ->
                        ask("Expected Blood expression")
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { expected ->
                                insert(
                                    raw.length,
                                    "\ntest \"$name\" {\n    assert $name($args) == $expected\n}\n",
                                )
                            }
                    }
                }
            }
            else -> {
                val target =
                    uiTargets(raw).firstOrNull { !it.app }
                        ?: error("Select a view with free draw and on functions.")
                val path = ask("Component keys separated by /", "root/button") ?: return@choose
                val keys = path.split("/")
                require(keys.all { it.matches(Regex("""[\w.-]+""")) }) {
                    "Enter literal key names."
                }
                val condition =
                    ask("Assertion after activation", "s.")?.takeIf { it.isNotEmpty() }
                        ?: return@choose
                val key =
                    "ui.key(\"" +
                        keys.first() +
                        "\")" +
                        keys.drop(1).joinToString("") { ".child(\"$it\")" }
                insert(
                    raw.length,
                    """

test "activate $path" {
    let s = ${target.model} {}
    let w = ui.Scene.open<${target.msg}>(64, 390.0, 844.0)
    let sh = ui.FakeShell {}
    let _ = w.step_with(s, mut sh, ui.OutlineText {}, ${target.draw})
    w.input_with(mut s, .Activate { id: $key }, ${target.draw}, ${target.on})
    assert $condition
}
""",
                )
            }
        }
    }
}

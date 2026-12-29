package dev.jetplugins.blood

import dev.jetplugins.blood.generated.BloodTypes as T

internal data class UiTarget(
    val offset: Int,
    val model: String,
    val msg: String,
    val app: Boolean,
    val draw: String = "draw",
    val on: String = "on",
    val native: Boolean = false,
) {
    fun adapter(template: String, initial: String): String {
        val wrapper = template.replace("State", "BloodPreviewState")
        val source =
            if (app)
                wrapper
                    .replace(".step_with(", ".step(")
                    .replace(".edit_with(", ".edit(")
                    .replace(", draw, on)", ")")
            else wrapper.replace(", draw, on)", ", $draw, $on)")
        return Regex("\\b(Model|Msg)\\b")
            .replace(source.replace("Model {}", "__initial__")) {
                if (it.value == "Model") model else msg
            }
            .replace("__initial__", initial.ifBlank { "$model {}" })
    }
}

// Preserve offsets, including comment and string spans. Never inspect text inside literals.
internal fun uiCode(text: String): String {
    val lexer = BloodLexer().apply { start(text) }
    val result = text.toCharArray()
    while (lexer.tokenType != null) {
        if (lexer.tokenType == Types.comment || lexer.tokenType == T.STRING)
            for (i in lexer.tokenStart until lexer.tokenEnd) if (result[i] != '\n') result[i] = ' '
        lexer.advance()
    }
    return String(result)
}

internal fun uiTargets(text: String): List<UiTarget> {
    if ("ui.App" !in text && "ui.View" !in text) return emptyList()
    val code = uiCode(text)
    val run = Regex("""\bui\s*\.\s*(?:app\s*\.\s*)?run\s*\(""").containsMatchIn(code)
    val native = run && Regex("""\bfn\s+main\s*\(""").containsMatchIn(code)
    val apps =
        Regex("""\bimpl\s+ui\.App\s*<\s*([\w.]+)\s*>\s+for\s+(\w+)""")
            .findAll(code)
            .map {
                UiTarget(
                    it.groups[2]!!.range.first,
                    it.groupValues[2],
                    it.groupValues[1],
                    true,
                    native = native,
                )
            }
            .toList()
    val result = apps.toMutableList()
    for (m in
        Regex(
                """\bfn\s+(\w+)\s*\(\s*\w+\s*:\s*(\w+)\s*,\s*mut\s+\w+\s*:\s*ui\.View\s*<\s*([\w.]+)\s*>"""
            )
            .findAll(code)) {
        val (name, model, msg) = m.destructured
        if (apps.any { it.model == model && it.msg == msg }) continue
        val handler =
            Regex(
                    """\bfn\s+(\w+)\s*\(\s*mut\s+\w+\s*:\s*$model\s*,\s*move\s+\w+\s*:\s*${Regex.escape(msg)}\s*,\s*move\s+\w+\s*:\s*ui\.Cmds\s*<"""
                )
                .findAll(code)
                .toList()
        val on = handler.find { it.groupValues[1] == "on" } ?: handler.singleOrNull()
        if (
            on != null &&
                (name == "draw" ||
                    run &&
                        Regex("""\b$name\s*,\s*${on.groupValues[1]}\s*\)""").containsMatchIn(code))
        )
            result +=
                UiTarget(
                    m.groups[1]!!.range.first,
                    model,
                    msg,
                    false,
                    name,
                    on.groupValues[1],
                    native,
                )
    }
    return result
}

internal fun previewSource(text: String): String {
    val code = uiCode(text)
    val ns = Regex("""(?m)^[ \t]*namespace[ \t]+[\w.]+""").find(code)
    val main = Regex("""(?m)^[ \t]*(?:(?:pub|priv)\s+)?fn\s+main\s*\(""").find(code)
    var view = text
    if (main != null) {
        var depth = 0
        for (i in main.range.last until code.length) {
            if (code[i] == '{') depth++
            if (code[i] == '}' && --depth == 0) {
                view =
                    text.replaceRange(
                        main.range.first,
                        i + 1,
                        "\n".repeat(text.substring(main.range.first, i + 1).count { it == '\n' }),
                    )
                break
            }
        }
    }
    return if (ns == null) "namespace preview\n$view"
    else view.replaceRange(ns.range, "namespace preview")
}

internal data class UiVariant(
    val name: String,
    val initial: String = "",
    val size: String = "Fit",
) {
    override fun toString() = name
}

internal fun uiVariants(catalog: String, path: String, model: String): List<UiVariant> {
    if (catalog.isBlank()) return emptyList()
    val sections =
        catalog
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .joinToString("\n")
            .split("[[preview]]")
    require(sections.first().trim().matches(Regex("""version\s*=\s*1"""))) {
        "Expected version = 1 in blood-pro-ui.toml"
    }
    return sections.drop(1).mapNotNull { section ->
        val values = mutableMapOf<String, String>()
        for (line in section.trim().lines()) {
            val match =
                Regex("""(name|file|model|initial|size)\s*=\s*"([^"]+)"""").matchEntire(line)
                    ?: error("Invalid preview entry: $line")
            val (key, value) = match.destructured
            require(values.put(key, value) == null) { "Duplicate preview key: $key" }
        }
        require("file" in values && "name" in values) { "Each preview needs a name and file" }
        if (values["file"] != path || (values["model"] ?: model) != model) null
        else
            UiVariant(values.getValue("name"), values["initial"].orEmpty(), values["size"] ?: "Fit")
    }
}

internal fun viewport(size: String): Pair<Int, Int>? {
    if (size == "Fit") return null
    val dims =
        size.lowercase().replace(" ", "").replace('×', 'x').split('x').map { it.toIntOrNull() ?: 0 }
    require(dims.size == 2 && dims.all { it in 100..4096 }) {
        "Use Fit or width × height (100–4096)"
    }
    return dims[0] to dims[1]
}

internal fun themeSource(source: String, light: Boolean): String {
    val code = uiCode(source)
    val matches = Regex("""\bui\.Theme\.(?:light|dark)\(\)""").findAll(code).toList()
    val out = StringBuilder(source)
    for (m in matches.asReversed()) out.replace(
        m.range.first,
        m.range.last + 1,
        if (light) "ui.Theme.light()" else "ui.Theme.dark()",
    )
    return out.toString()
}

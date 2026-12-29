package dev.jetplugins.blood

import com.google.gson.GsonBuilder
import com.intellij.codeInsight.daemon.*
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement

internal data class Route(
    val method: String,
    val path: String,
    val name: String,
    val pos: Int,
    val pathStart: Int,
    val args: IntRange,
) {
    val keys
        get() = Regex("""\{(\w+)}""").findAll(path).map { it.groupValues[1] }.toList()

    val identity
        get() = method + " " + path.replace(Regex("""\{\w+}"""), "{}")

    fun request() =
        "### $name\n$method http://localhost:8080" +
            path.replace(Regex("""\{(\w+)}""")) { "{{" + it.groupValues[1] + "}}" } +
            "\n"

    override fun toString() = "$method   $path    ·    $name"
}

internal fun routes(text: String): List<Route> {
    val code = uiCode(text)
    return Regex(
            """@http\.(get|head|post|put|patch|delete|options)\s*\(\s*path\s*:\s*"(/[^"\r\n]*)"[^)]*\)\s*(?:@http\.\w+\([^)]*\)\s*)*(?:pub\s+)?fn\s+(\w+)\s*\(([^()]*)\)"""
        )
        .findAll(text)
        .filter { code[it.range.first] == '@' }
        .map { m ->
            Route(
                m.groupValues[1].uppercase(),
                m.groupValues[2],
                m.groupValues[3],
                m.groups[3]!!.range.first,
                m.groups[2]!!.range.first,
                m.groups[4]!!.range,
            )
        }
        .toList()
}

internal fun BloodContext.http() {
    val all = routes(text)
    val duplicate = all.groupBy { it.identity }.filterValues { it.size > 1 }.values.flatten()
    val actions =
        listOf(
            "Go to endpoint",
            "Generate HTTP requests",
            "Check routes",
            "Rename path parameter",
            "Add missing parameters",
            "Export OpenAPI skeleton",
        )
    choose("HTTP Services", actions) { choice ->
        require(all.isNotEmpty()) { "No annotated HTTP service operations in this file." }
        when (actions.indexOf(choice)) {
            1 -> show("Endpoints.http", all.joinToString("\n") { it.request() }, true)
            2 ->
                details(
                    "Route checks",
                    all.flatMap { r ->
                            listOfNotNull(if (r in duplicate) "Conflicting route    $r" else null) +
                                r.keys
                                    .filter {
                                        !Regex("""\b$it\s*:""")
                                            .containsMatchIn(text.substring(r.args))
                                    }
                                    .map { "Missing $it    ·    $r" }
                        }
                        .joinToString("\n")
                        .ifBlank { "No duplicate paths or missing parameters detected." },
                )
            5 -> {
                require(duplicate.isEmpty()) { "Resolve duplicate routes first." }
                val paths =
                    all.groupBy { it.path }
                        .mapValues { (_, items) ->
                            items.associate { r ->
                                r.method.lowercase() to
                                    mapOf(
                                        "parameters" to
                                            r.keys.distinct().map {
                                                mapOf(
                                                    "name" to it,
                                                    "in" to "path",
                                                    "required" to true,
                                                    "schema" to mapOf("type" to "string"),
                                                )
                                            },
                                        "responses" to
                                            mapOf("default" to mapOf("description" to "Response")),
                                    )
                            }
                        }
                val spec =
                    mapOf(
                        "openapi" to "3.0.3",
                        "info" to mapOf("title" to "Blood service", "version" to "1.0"),
                        "paths" to paths,
                    )
                show("openapi.json", GsonBuilder().setPrettyPrinting().create().toJson(spec), true)
            }
            else ->
                choose("Endpoints", all) { r ->
                    val ed = requireNotNull(editor)
                    val args = text.substring(r.args)
                    when (actions.indexOf(choice)) {
                        0 -> {
                            ed.caretModel.moveToOffset(r.pos)
                            ed.scrollingModel.scrollToCaret(
                                com.intellij.openapi.editor.ScrollType.CENTER
                            )
                        }
                        4 -> {
                            val missing =
                                r.keys.distinct().filter {
                                    !Regex("""\b$it\s*:""").containsMatchIn(args)
                                }
                            require(missing.isNotEmpty()) { "All path parameters are present." }
                            edit(
                                choice,
                                r.args,
                                (listOf(args.trim().removeSuffix(",")) + missing.map { "$it: str" })
                                    .filter { it.isNotEmpty() }
                                    .joinToString(),
                                true,
                            )
                        }
                        else ->
                            choose("Path parameters", r.keys) { old ->
                                val replacement = ask("New parameter name", old)
                                if (replacement != null) {
                                    require(valid(replacement) && replacement !in r.keys) {
                                        "Choose a unique identifier."
                                    }
                                    val arg =
                                        Regex("""\b$old(?=\s*:)""").findAll(args).singleOrNull()
                                            ?: error("Expected one matching parameter.")
                                    val edits =
                                        listOf(
                                            Edit(
                                                TextRange.from(r.pathStart, r.path.length),
                                                r.path.replace("{$old}", "{$replacement}"),
                                                true,
                                            ),
                                            Edit(
                                                TextRange.from(
                                                    r.args.first + arg.range.first,
                                                    old.length,
                                                ),
                                                replacement,
                                                true,
                                            ),
                                        )
                                    review(choice, mapOf(sourceFile() to edits))
                                }
                            }
                    }
                }
        }
    }
}

class RouteMarkers : LineMarkerProvider, DumbAware {
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        if (element.firstChild != null || (element.parent as? NameNode)?.kind != "fn") return null
        val file = element.containingFile
        val start = (element.textOffset - 1000).coerceAtLeast(0)
        val end = (element.textOffset + 2000).coerceAtMost(file.textLength)
        val snippet = file.viewProvider.contents.subSequence(start, end).toString()
        if (!snippet.contains("@http.")) return null
        val route =
            routes(snippet).firstOrNull { it.pos + start == element.textOffset } ?: return null
        return NavigationGutterIconBuilder.create(AllIcons.General.Web)
            .setTarget(element)
            .setTooltipText("Create HTTP request")
            .createLineMarkerInfo(element) { _, leaf ->
                BloodContext(leaf.project, null, leaf.containingFile.virtualFile)
                    .show(route.name + ".http", route.request(), true)
            }
    }
}

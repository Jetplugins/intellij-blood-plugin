package dev.jetplugins.blood

import com.google.gson.JsonObject
import com.intellij.codeInsight.daemon.*
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.diff.*
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.icons.AllIcons
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement

internal fun expanded(data: JsonObject): String =
    data
        .rows("items")
        .joinToString("\n\n") { item ->
            item.field("source").ifBlank {
                "// " + item.field("name") + " · " + item.field("error")
            }
        }
        .ifBlank { error("No generated declarations for this symbol.") }

private val previous = Key.create<MutableMap<String, String>>("blood.expansions")

internal fun BloodContext.expand(symbol: String) {
    json("show", "--expanded", symbol) { response ->
        val code = expanded(response)
        val seen =
            project.getUserData(previous)
                ?: mutableMapOf<String, String>().also { project.putUserData(previous, it) }
        val old = seen.put(root.path + "#" + symbol, code)
        val vf =
            com.intellij.testFramework
                .LightVirtualFile("$symbol.generated.blood", BloodFileType, code)
                .apply { isWritable = false }
        indexExpansion(symbol, vf, code)
        if (old != null && old != code) {
            val f = DiffContentFactory.getInstance()
            DiffManager.getInstance()
                .showDiff(
                    project,
                    SimpleDiffRequest(
                        symbol,
                        f.create(project, old, BloodFileType),
                        f.create(project, code, BloodFileType),
                        "Previous expansion",
                        "Current expansion",
                    ),
                )
        } else OpenFileDescriptor(project, vf).navigateInEditor(project, true)
    }
}

internal fun BloodContext.expandAtCaret() {
    val ns = Regex("""(?m)^\s*namespace\s+([\w.]+)""").find(uiCode(text))?.groupValues?.get(1)
    ask("Qualified type or service", listOfNotNull(ns, word).joinToString("."))
        ?.takeIf { it.matches(Regex("""[\w.]+""")) }
        ?.let { expand(it) }
}

class DeriveMarkers : LineMarkerProvider, DumbAware {
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        if (element.firstChild != null || element.textLength != 6 || element.text != "derive")
            return null
        val f = element.containingFile
        val pos = element.textOffset
        val raw = f.text
        if (raw.getOrNull(pos - 1) != '@') return null
        val name =
            Regex(
                    """^derive\s*\([^)]*\)\s*(?:@\w+\([^)]*\)\s*)*(?:(?:pub|priv)\s+)?(?:struct|enum|service)\s+(\w+)"""
                )
                .find(uiCode(raw.substring(pos, minOf(pos + 2048, raw.length))))
                ?.groupValues
                ?.get(1) ?: return null
        val symbol = listOf(f.ns(pos), name).filter { it.isNotBlank() }.joinToString(".")
        return NavigationGutterIconBuilder.create(AllIcons.Actions.ShowCode)
            .setTarget(element)
            .setTooltipText("Show generated code for $symbol")
            .createLineMarkerInfo(element) { _, leaf ->
                val ctx = BloodContext(leaf.project, null, leaf.containingFile.virtualFile)
                ctx.safe { ctx.expand(symbol) }
            }
    }
}

internal fun BloodContext.compilerUsages() {
    val symbol =
        ask("Qualified symbol, including generated bindings", word)?.takeIf {
            it.matches(Regex("""[\w.]+"""))
        } ?: return
    json("show", "--callers", "--kind", "all", symbol) { data ->
        val list =
            data.rows("callers").mapNotNull { row ->
                val line = row.field("line").toIntOrNull() ?: return@mapNotNull null
                BloodLocation(
                    row.field("file"),
                    line,
                    1,
                    row.field("name") + " · " + row.field("kind"),
                )
            }
        if (list.isEmpty()) details("Compiler Usages", "No source callers reported for $symbol.")
        else choose("Compiler usages of $symbol", list) { goto(it.path, it.line) }
    }
}

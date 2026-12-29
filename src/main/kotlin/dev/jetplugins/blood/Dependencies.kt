package dev.jetplugins.blood

import com.intellij.openapi.application.*
import com.intellij.openapi.vfs.*
import com.intellij.psi.search.*
import com.intellij.util.concurrency.AppExecutorUtil

internal fun capabilityEdges(source: String): List<String> {
    val code = uiCode(source)
    val deps = Regex("""\b(Dep|Grant)\s*\{""").findAll(code)
    return deps
        .mapNotNull { m ->
            val end = code.indexOf('}', m.range.last)
            if (end < 0) return@mapNotNull null
            val body = source.substring(m.range.first, end)
            val path =
                if (m.groupValues[1] == "Grant")
                    Regex("""\bvia\s*:\s*\[([^]]+)]""")
                        .find(body)
                        ?.groupValues
                        ?.get(1)
                        ?.replace("\"", "")
                        ?.replace(",", " → ")
                else Regex("""\bname\s*:\s*"([\w.-]+)"""").find(body)?.groupValues?.get(1)
            if (path == null) return@mapNotNull null
            val caps =
                Regex("""\bcaps\s*:\s*\[([^]]+)]""").find(body)?.groupValues?.get(1)
                    ?: "no explicit capabilities"
            "→ $path    ·    $caps" +
                if (Regex("""allow_ffi\s*:\s*true""").containsMatchIn(body)) "    ·    FFI" else ""
        }
        .toList()
}

internal fun BloodContext.dependencies() {
    val owner = project
    ReadAction.nonBlocking<Map<String, VirtualFile>> {
            FileTypeIndex.getFiles(BloodFileType, GlobalSearchScope.projectScope(owner))
                .filter { it.name == "package.blood" && it.length < 1024 * 1024 }
                .flatMap { vf ->
                    capabilityEdges(VfsUtilCore.loadText(vf)).map { edge ->
                        (owner.relativeUi(vf) + "   " + edge) to vf
                    }
                }
                .toMap()
        }
        .inSmartMode(owner)
        .expireWith(owner)
        .finishOnUiThread(ModalityState.defaultModalityState()) { edges ->
            choose("Declared dependencies and grants", edges.keys.sorted()) { row ->
                com.intellij.openapi.fileEditor.FileEditorManager.getInstance(project)
                    .openFile(edges.getValue(row), true)
            }
        }
        .submit(AppExecutorUtil.getAppExecutorService())
}

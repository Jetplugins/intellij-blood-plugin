package dev.jetplugins.blood

import com.intellij.openapi.application.*
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.vfs.*
import com.intellij.psi.search.*
import com.intellij.util.concurrency.AppExecutorUtil

internal fun capabilityEdges(source: String): List<String> {
    return manifestEdges(source)
        .mapNotNull { edge ->
            val body = source.substring(edge.start, edge.end)
            val path =
                if (edge.grant)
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
                (edge.source?.let { "    ·    .$it" } ?: "") +
                if (Regex("""allow_ffi\s*:\s*true""").containsMatchIn(body)) "    ·    FFI" else ""
        }
        .toList()
}

internal fun BloodContext.dependencies() {
    val owner = project
    ReadAction.nonBlocking<Map<String, VirtualFile>> {
            FileTypeIndex.getFiles(BloodFileType, GlobalSearchScope.projectScope(owner))
                .filter {
                    it.name in setOf("package.blood", "workspace.blood") && it.length < 1024 * 1024
                }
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
                OpenFileDescriptor(project, edges.getValue(row)).navigateInEditor(project, true)
            }
        }
        .submit(AppExecutorUtil.getAppExecutorService())
}

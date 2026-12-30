package dev.jetplugins.blood

import com.intellij.openapi.application.*
import com.intellij.openapi.util.Key
import com.intellij.psi.*
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.util.concurrency.AppExecutorUtil
import java.security.MessageDigest

internal data class Fingerprint(val header: String, val body: String)

internal fun diffFunctions(previous: Map<String, Fingerprint>, current: Map<String, Fingerprint>) =
    (current.keys + previous.keys)
        .mapNotNull { key ->
            val a = previous[key]
            val b = current[key]
            val kind =
                when {
                    a == null -> "Added"
                    b == null -> "Removed"
                    a.header != b.header -> "Signature"
                    a.body != b.body -> "Body"
                    else -> return@mapNotNull null
                }
            key to kind
        }
        .toMap()

private val lastCheck = Key.create<Pair<String, Map<String, Fingerprint>>>("blood.last.impact")

private fun fingerprint(s: String) =
    java.util.Base64.getEncoder()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))

internal fun affected(
    file: PsiFile,
    previous: Map<String, Fingerprint>?,
): Pair<Map<String, Fingerprint>, List<InsightRow>> {
    val source = file.text
    val targets = linkedMapOf<String, NameNode>()
    val snapshot = linkedMapOf<String, Fingerprint>()
    for (fn in file.names()) {
        if (fn.kind != "fn") continue
        val body = fn.body() ?: continue
        val name = file.ns(fn.textOffset) + "." + fn.text
        var key = name
        var i = 1
        while (key in targets) key = "$name #" + (++i)
        targets[key] = fn
        snapshot[key] =
            Fingerprint(
                fingerprint(
                    source.substring(fn.parent.textRange.startOffset, body.textRange.startOffset)
                ),
                fingerprint(body.text),
            )
    }
    val rows = mutableListOf<InsightRow>()
    if (previous == null) return snapshot to rows
    val seen = mutableSetOf<PsiElement>()
    val queue = ArrayDeque<NameNode>()
    fun add(node: PsiElement, kind: String, name: String, why: String) {
        if (!seen.add(node)) return
        val f = node.containingFile
        val doc = f.viewProvider.document ?: return
        val line = doc.getLineNumber(node.textOffset)
        val loc =
            BloodLocation(
                f.virtualFile.path,
                line + 1,
                node.textOffset - doc.getLineStartOffset(line) + 1,
                why,
            )
        rows += InsightRow(kind, (line + 1).toString(), name, why + "  ·  " + f.name, loc)
        if (node is NameNode) queue.add(node)
    }
    for ((key, kind) in diffFunctions(previous, snapshot)) {
        val node = targets[key]
        if (node == null)
            rows +=
                InsightRow(
                    kind,
                    "—",
                    key,
                    "Removed declaration. Its former callers may no longer resolve.",
                )
        else add(node, kind, key, "Changed since the previous check")
    }
    while (queue.isNotEmpty() && seen.size < 100) {
        val fn = queue.removeFirst()
        ReferencesSearch.search(fn)
            .forEach(
                com.intellij.util.Processor { ref ->
                    val at = ref.element
                    val owner = CallGraph.owner(at)
                    if (owner != null) add(owner, "Caller", owner.text, "References " + fn.text)
                    else {
                        val test =
                            generateSequence(at.parent) { it.parent }
                                .firstOrNull { it.bloodTestName() != null }
                        if (test != null)
                            add(test, "Test", test.bloodTestName()!!, "References " + fn.text)
                    }
                    seen.size < 100
                }
            )
    }
    return snapshot to rows
}

internal fun BloodContext.estimateImpact(done: () -> Unit) {
    val active = file
    if (active == null || active.fileType != BloodFileType) {
        done()
        return
    }
    val previous = project.getUserData(lastCheck)?.takeIf { it.first == active.path }?.second
    ReadAction.nonBlocking<Pair<Map<String, Fingerprint>, List<InsightRow>>> {
            PsiManager.getInstance(project).findFile(active)?.let { affected(it, previous) }
                ?: (emptyMap<String, Fingerprint>() to emptyList())
        }
        .inSmartMode(project)
        .withDocumentsCommitted(project)
        .expireWith(project)
        .finishOnUiThread(ModalityState.defaultModalityState()) { (now, rows) ->
            project.putUserData(lastCheck, active.path to now)
            val summary =
                when {
                    previous == null ->
                        "Saved a snapshot of " +
                            now.size +
                            " functions in " +
                            active.name +
                            ". Run again after editing to trace callers and tests."
                    rows.isEmpty() ->
                        "No function changes since the previous check in " + active.name
                    else ->
                        "Estimated from resolved references in the current project. Caller search stops at 100 declarations."
                }
            explore("Source impact", summary, rows, listOf("Change", "Line", "Declaration"))
            done()
        }
        .submit(AppExecutorUtil.getAppExecutorService())
}

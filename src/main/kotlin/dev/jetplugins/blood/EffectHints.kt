package dev.jetplugins.blood

import com.intellij.codeInsight.hints.*
import com.intellij.codeInspection.*
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.*
import com.intellij.psi.util.*
import com.intellij.ui.components.JBLabel
import dev.jetplugins.blood.engine.BloodTypes as E
import dev.jetplugins.blood.generated.BloodTypes as T

internal fun declaredEffects(fn: NameNode): Map<String, List<String>> {
    if (fn.kind != "fn") return emptyMap()
    return CachedValuesManager.getCachedValue(fn) {
        val file = fn.containingFile
        val body = fn.body()
        val header =
            if (body == null) ""
            else file.viewProvider.contents.subSequence(fn.textOffset, body.textOffset).toString()
        val result =
            if ("needs" !in header && "fails" !in header) emptyMap()
            else
                effectClause.findAll(uiCode(header)).associate { m ->
                    m.groupValues[1] to
                        m.groupValues[2]
                            .split(',')
                            .map { it.trim() }
                            .filter { it.matches(Regex("""\w+(\.\w+)*""")) }
                }
        CachedValueProvider.Result.create(result, file)
    }
}

internal fun testProviders(
    services: List<String>,
    diskFailure: Boolean = false,
    logSimulation: Boolean = false,
): List<String> {
    val all = linkedSetOf<String>()
    for (service in services) when (service) {
        "std.Log",
        "std.sim.Log" -> if (logSimulation) all += "std.Log.Sim" else return emptyList()
        "std.sys.Clock" -> all += "std.sys.Clock.Fixed"
        "std.sys.Fs" ->
            if (diskFailure) all += listOf("std.sim.SimDisk", "std.sys.SimFs")
            else all += "std.sys.MemFs"
        else -> return emptyList()
    }
    return all.toList()
}

internal fun NameNode.supportsLogSimulation(needs: List<String>) =
    needs.any { it == "std.Log" || it == "std.sim.Log" } &&
        project.libraryMembers("std.Log").any { it.name == "Sim" }

private fun NameNode.isolatedProviders(needs: List<String>) =
    testProviders(needs, logSimulation = supportsLogSimulation(needs))

internal fun callEffects(call: NameNode): Map<String, List<String>> {
    if (call.kind != null || call.nextCode()?.node?.elementType != T.ARGUMENTS) return emptyMap()
    if (com.intellij.openapi.project.DumbService.isDumb(call.project)) return emptyMap()
    return CachedValuesManager.getCachedValue(call) {
        CachedValueProvider.Result.create(
            call.target()?.let(::declaredEffects).orEmpty(),
            PsiModificationTracker.MODIFICATION_COUNT,
            call.containingFile,
        )
    }
}

class EffectHints : InlayHintsProvider<NoSettings> {
    override val name = "Blood call effects"
    override val key = SettingsKey<NoSettings>("blood.call.effects")
    override val group = InlayGroup.OTHER_GROUP
    override val previewText: String? = null

    override fun createSettings() = NoSettings()

    override fun createConfigurable(settings: NoSettings) =
        object : ImmediateConfigurable {
            override fun createComponent(listener: ChangeListener) =
                JBLabel("Show services and failures declared by resolved functions.")
        }

    override fun getCollectorFor(
        file: PsiFile,
        editor: Editor,
        settings: NoSettings,
        sink: InlayHintsSink,
    ) =
        object : FactoryInlayHintsCollector(editor) {
            override fun collect(
                element: PsiElement,
                editor: Editor,
                sink: InlayHintsSink,
            ): Boolean {
                if (element is NameNode) {
                    val effects = callEffects(element)
                    val hint =
                        effects.entries
                            .filter { it.value.isNotEmpty() }
                            .joinToString(" · ") { (kind, types) ->
                                kind +
                                    " " +
                                    types.joinToString(limit = 3) { it.substringAfterLast('.') }
                            }
                    if (hint.isNotEmpty())
                        sink.addInlineElement(
                            element.nextCode()!!.textRange.endOffset,
                            true,
                            factory.smallText("  " + hint),
                            false,
                        )
                }
                return true
            }
        }
}

internal fun missingEffects(call: NameNode): Map<String, List<String>> {
    val effects = callEffects(call)
    if (effects.isEmpty()) return emptyMap()
    val owner = CallGraph.owner(call) ?: return emptyMap()
    val existing = declaredEffects(owner)
    val ref = call.containingFile.referenceAt(call.textOffset) ?: return emptyMap()
    val scope =
        generateSequence(ref.parent) { it.parent }.mapNotNull { it.node?.elementType }.toSet()
    return effects
        .mapValues { (kind, types) ->
            if (
                kind == "needs" && E.PROVIDE_EXPR in scope ||
                    kind == "fails" &&
                        (E.TRY_EXPR in scope || call.nextCode()?.nextCode()?.text != "?")
            )
                emptyList()
            else types - existing[kind].orEmpty().toSet()
        }
        .filterValues { it.isNotEmpty() }
}

class EffectInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean) =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is NameNode) return
                val absent = missingEffects(element)
                if (absent.isEmpty()) return
                val fixes = mutableListOf<LocalQuickFix>(DeclareEffects())
                if (
                    element.prevCode()?.text != "." &&
                        element.isolatedProviders(absent["needs"].orEmpty()).isNotEmpty()
                )
                    fixes += ProvideTestEffects()
                holder.registerProblem(
                    element,
                    "Call requires " +
                        absent.entries.joinToString(" · ") {
                            it.key + " " + it.value.joinToString()
                        },
                    ProblemHighlightType.WEAK_WARNING,
                    *fixes.toTypedArray(),
                )
            }
        }
}

private class DeclareEffects : LocalQuickFix {
    override fun getFamilyName() = "Declare missing Blood effects"

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val call = descriptor.psiElement as? NameNode ?: return
        val fn = CallGraph.owner(call) ?: return
        val old = effectHeader(fn)
        var header = old
        for ((kind, names) in missingEffects(call)) header =
            try {
                changeEffect(header, kind, names, false)
            } catch (_: IllegalArgumentException) {
                return
            }
        PsiDocumentManager.getInstance(project)
            .getDocument(call.containingFile)
            ?.replaceString(fn.textOffset, fn.textOffset + old.length, header)
    }
}

private class ProvideTestEffects : LocalQuickFix {
    override fun getFamilyName() = "Provide isolated test services"

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val call = descriptor.psiElement as? NameNode ?: return
        val services = call.isolatedProviders(missingEffects(call)["needs"].orEmpty())
        if (services.isEmpty() || call.prevCode()?.text == ".") return
        val doc = PsiDocumentManager.getInstance(project).getDocument(call.containingFile) ?: return
        val start = call.textOffset
        val group = call.nextCode() ?: return
        val end = (group.nextCode()?.takeIf { it.text == "?" } ?: group).textRange.endOffset
        doc.replaceString(
            start,
            end,
            "provide { " +
                services.joinToString() +
                " } { " +
                doc.charsSequence.subSequence(start, end) +
                " }",
        )
    }
}

package dev.jetplugins.blood

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.markup.*
import com.intellij.psi.PsiFile

internal data class Lifetime(
    val name: String,
    val events: List<InsightRow>,
    val start: Int,
    val end: Int,
)

internal fun lifetime(psi: PsiFile, target: NameNode): Lifetime {
    require(target.containingFile == psi && target.isLocal) {
        "Choose a local variable or parameter."
    }
    val doc = psi.viewProvider.document!!
    val names = psi.names()
    fun uses(binding: NameNode) = names.filter {
        it == binding || (it.name == binding.name && it.kind == null && it.target() == binding)
    }
    val refs = uses(target)
    val events = mutableListOf<Pair<Int, InsightRow>>()
    fun record(n: NameNode, kind: String, message: String) {
        val offset = n.textOffset
        val line = doc.getLineNumber(offset)
        val start = doc.getLineStartOffset(line)
        val code =
            doc.charsSequence.subSequence(start, doc.getLineEndOffset(line)).toString().trim()
        events +=
            offset to
                InsightRow(
                    kind,
                    (line + 1).toString(),
                    code,
                    message + "\n" + code,
                    BloodLocation(psi.virtualFile.path, line + 1, offset - start + 1, message),
                )
    }
    val loans = mutableListOf<Triple<Int, NameNode, NameNode>>()
    for (ref in refs.drop(1)) {
        val call = ref.parent.prevCode() as? NameNode ?: continue
        val fn = call.target()?.takeIf { it.kind == "fn" && it.body() != null } ?: continue
        if (!Regex("""->\s*view\b""").containsMatchIn(effectHeader(fn))) continue
        val binding =
            call
                .prevCode()
                ?.takeIf { it.text == "=" }
                ?.prevCode()
                ?.children
                ?.filterIsInstance<NameNode>()
                ?.singleOrNull() ?: continue
        if (binding.kind != "let") continue
        val last = uses(binding).last()
        if (last != binding) {
            loans += Triple(ref.textOffset, binding, last)
            record(
                last,
                "Last view use",
                "Last visible use of ${binding.name}, a view returned by ${call.name}.",
            )
        }
    }
    for (ref in refs) {
        val loan = loans.firstOrNull { it.first == ref.textOffset }
        val active = loans.firstOrNull { ref.textOffset in it.first + 1 until it.third.textOffset }
        val op = ref.prevCode()?.text
        when {
            ref == target -> record(ref, "Declaration", "The binding ${target.name} starts here.")
            loan != null ->
                record(
                    ref,
                    "Borrow",
                    "The result ${loan.second.name} may borrow ${target.name} until line ${doc.getLineNumber(loan.third.textOffset)+1}.",
                )
            active != null && op in listOf("move", "mut") ->
                record(
                    ref,
                    "Possible conflict",
                    "The view \u2018${active.second.name}\u2019 may still borrow ${target.name}. Move or mutate it after line ${doc.getLineNumber(active.third.textOffset)+1}, or check the compiler report.",
                )
            op == "move" ->
                record(ref, "Move", "Ownership of ${target.name} is explicitly transferred here.")
            op == "mut" ->
                record(ref, "Mutable access", "The call requests mutable access to ${target.name}.")
            else -> record(ref, "Read", "This expression reads ${target.name}.")
        }
    }
    return Lifetime(
        target.name,
        events.sortedBy { it.first }.map { it.second },
        loans.minOfOrNull { it.first } ?: target.textOffset,
        loans.maxOfOrNull { it.third.textRange.endOffset } ?: refs.last().textRange.endOffset,
    )
}

internal fun BloodContext.borrowTimeline() {
    val psi = sourceFile()
    val target =
        psi.findElementAt(offset)?.target()
            ?: psi.findElementAt(offset - 1)?.target()
            ?: error("Select a local variable or parameter.")
    val span = lifetime(psi, target)
    val model = editor!!.markupModel
    val mark =
        model.addRangeHighlighter(
            EditorColors.SEARCH_RESULT_ATTRIBUTES,
            span.start,
            span.end,
            HighlighterLayer.SELECTION - 1,
            HighlighterTargetArea.EXACT_RANGE,
        )
    try {
        explore(
            "Ownership of " + span.name,
            "${psi.name}  ·  Estimated lifetime\nRun the compiler to confirm potential conflicts.",
            span.events,
            selected = span.events.indexOfFirst { it.event.contains("conflict") }.coerceAtLeast(0),
        )
    } finally {
        model.removeHighlighter(mark)
    }
}

class BorrowAction : com.intellij.openapi.project.DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible =
            e.getData(CommonDataKeys.VIRTUAL_FILE)?.fileType == BloodFileType &&
                e.getData(CommonDataKeys.EDITOR) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val c =
            BloodContext(
                e.project ?: return,
                e.getData(CommonDataKeys.EDITOR),
                e.getData(CommonDataKeys.VIRTUAL_FILE),
            )
        com.intellij.openapi.project.DumbService.getInstance(c.project).smartInvokeLater {
            if (c.editor?.isDisposed == false) c.safe { c.borrowTimeline() }
        }
    }
}

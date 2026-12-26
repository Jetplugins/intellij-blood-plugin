package dev.jetplugins.blood

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.formatting.*
import com.intellij.formatting.service.*
import com.intellij.lang.ASTNode
import com.intellij.psi.*
import com.intellij.psi.formatter.common.AbstractBlock
import com.intellij.util.execution.ParametersListUtil
import dev.jetplugins.blood.generated.BloodTypes as T

class NativeFormatter : FormattingModelBuilder {
    override fun createModel(context: FormattingContext) =
        FormattingModelProvider.createFormattingModelForPsiFile(
            context.containingFile,
            BloodBlock(context.node, null, context.codeStyleSettings.getCommonSettings(Blood)),
            context.codeStyleSettings,
        )
}

private class BloodBlock(
    node: ASTNode,
    private val indentation: Indent?,
    private val style: com.intellij.psi.codeStyle.CommonCodeStyleSettings,
) : AbstractBlock(node, null, null) {
    override fun buildChildren(): List<Block> {
        val nested = myNode.elementType in setOf(T.BLOCK, T.ARGUMENTS, T.ARRAY)
        return generateSequence(myNode.firstChildNode) { it.treeNext }
            .filter { it.elementType != TokenType.WHITE_SPACE && it.textLength > 0 }
            .map {
                BloodBlock(
                    it,
                    if (
                        nested &&
                            it != myNode.firstChildNode &&
                            it.elementType !in setOf(T.RB, T.RP, T.RS)
                    )
                        Indent.getNormalIndent()
                    else Indent.getNoneIndent(),
                    style,
                )
            }
            .toList()
    }

    override fun isLeaf() = myNode.firstChildNode == null

    override fun getIndent() = indentation

    override fun getChildAttributes(newChildIndex: Int) =
        ChildAttributes(Indent.getNormalIndent(), null)

    override fun getSpacing(child1: Block?, child2: Block): Spacing? {
        val a = (child1 as? BloodBlock)?.node ?: return null
        val b = (child2 as BloodBlock).node
        if (
            b.elementType == T.GENERIC_PARAMS ||
                a.elementType == T.GENERIC_PARAMS && b.elementType == T.ARGUMENTS
        )
            return Spacing.createSpacing(0, 0, 0, false, 0)
        val l = a.text
        val r = b.text
        fun space(option: Boolean) = if (option) 1 else 0
        val spaces =
            when {
                a.elementType == Types.comment ->
                    return Spacing.createSpacing(0, 0, 1, true, style.KEEP_BLANK_LINES_IN_CODE)
                l == "," && r !in listOf(")", "]", "}") -> space(style.SPACE_AFTER_COMMA)
                l in listOf("=", "+=", "-=", "*=", "/=") ||
                    r in listOf("=", "+=", "-=", "*=", "/=") ->
                    space(style.SPACE_AROUND_ASSIGNMENT_OPERATORS)
                r == "-" && a.elementType in setOf(T.USAGE, T.NUMBER, T.ARGUMENTS) ->
                    space(style.SPACE_AROUND_ADDITIVE_OPERATORS)
                l == "-" &&
                    a.psi.prevCode()?.node?.elementType in setOf(T.USAGE, T.NUMBER, T.ARGUMENTS) ->
                    space(style.SPACE_AROUND_ADDITIVE_OPERATORS)
                l == "+" || r == "+" -> space(style.SPACE_AROUND_ADDITIVE_OPERATORS)
                l in listOf("*", "/", "%") || r in listOf("*", "/", "%") ->
                    space(style.SPACE_AROUND_MULTIPLICATIVE_OPERATORS)
                l in listOf("<", ">", "-", "!", "?") || r in listOf("<", ">", "?") -> return null
                l in listOf("(", "[", ".", "@") || r in listOf(",", ":", ";", ".", "]", ")") -> 0
                l == "{" && r == "}" -> 0
                b.elementType == T.ARGUMENTS &&
                    a.elementType in setOf(T.USAGE, T.BINDING, T.ARGUMENTS) -> 0
                b.elementType == T.ARRAY && a.elementType == T.USAGE -> 0
                else -> 1
            }
        return Spacing.createSpacing(spaces, spaces, 0, true, style.KEEP_BLANK_LINES_IN_CODE)
    }
}

class ExternalFormatter : AsyncDocumentFormattingService() {
    override fun getFeatures() = setOf(FormattingService.Feature.AD_HOC_FORMATTING)

    override fun canFormat(file: PsiFile) =
        file is BloodFile &&
            file.project.tools().external &&
            com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(file.project)

    override fun getNotificationGroupId() = "Blood Pro"

    override fun getName() = "Blood external formatter"

    override fun createFormattingTask(request: AsyncFormattingRequest): FormattingTask =
        object : FormattingTask {
            @Volatile private var handler: CapturingProcessHandler? = null
            @Volatile private var canceled = false

            override fun cancel(): Boolean {
                canceled = true
                handler?.destroyProcess()
                return true
            }

            override fun run() {
                try {
                    val s = request.context.project.tools()
                    require(s.formatter.isNotBlank()) {
                        "Choose a formatter in Settings | Languages & Frameworks | Blood"
                    }
                    // Synchronous reformatting can hold the write lock while waiting for stdin.
                    val source = request.documentText
                    val process =
                        CapturingProcessHandler(
                            GeneralCommandLine(
                                    listOf(s.formatter) + ParametersListUtil.parse(s.formatArgs)
                                )
                                .withWorkDirectory(
                                    request.context.project.basePath?.takeIf {
                                        java.io.File(it).isDirectory
                                    }
                                )
                                .withCharset(Charsets.UTF_8)
                        )
                    handler = process
                    if (canceled) {
                        process.destroyProcess()
                        return
                    }
                    val input =
                        com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService()
                            .submit {
                                process.processInput.use {
                                    it.write(source.toByteArray())
                                }
                            }
                    val out = process.runProcess(20000)
                    if (canceled) return
                    check(!out.isTimeout && out.exitCode == 0) {
                        out.stderr.ifBlank { "Formatter failed or timed out" }
                    }
                    input.get()
                    check(out.stdout.isNotBlank() || source.isBlank()) {
                        "Formatter returned no source"
                    }
                    request.onTextReady(
                        com.intellij.openapi.util.text.StringUtil.convertLineSeparators(out.stdout)
                    )
                } catch (e: com.intellij.openapi.progress.ProcessCanceledException) {
                    throw e
                } catch (e: Exception) {
                    if (!canceled) request.onError("Blood formatting failed", e.message.orEmpty())
                }
            }
        }
}

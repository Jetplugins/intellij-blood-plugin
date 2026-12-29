package dev.jetplugins.blood

import com.google.gson.*
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.*
import com.intellij.openapi.progress.*
import com.intellij.openapi.project.*
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.*
import com.intellij.testFramework.LightVirtualFile
import java.io.File

internal fun JsonObject.field(key: String) =
    get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

internal fun JsonObject.rows(key: String) =
    get(key)
        ?.takeIf { it.isJsonArray }
        ?.asJsonArray
        ?.filter { it.isJsonObject }
        ?.map { it.asJsonObject }
        .orEmpty()

internal class BloodContext(val project: Project, val editor: Editor?, val file: VirtualFile?) {
    val root = File(file?.manifest()?.parent?.path ?: requireNotNull(project.basePath))
    val text
        get() = editor?.document?.text.orEmpty()

    val offset
        get() = editor?.caretModel?.offset ?: 0

    val word
        get() =
            editor?.selectionModel?.selectedText
                ?: Regex("""\w+""")
                    .findAll(text)
                    .firstOrNull { offset in it.range.first..it.range.last + 1 }
                    ?.value
                    .orEmpty()

    fun fail(message: String) = Messages.showErrorDialog(project, message.take(2400), "Blood")

    fun confirm(message: String, action: String) =
        Messages.showOkCancelDialog(
            project,
            message,
            "Blood",
            action,
            "Cancel",
            Messages.getQuestionIcon(),
        ) == Messages.OK

    fun ask(label: String, initial: String = "") =
        Messages.showInputDialog(project, label, "Blood", null, initial, null)?.trim()

    fun <T : Any> choose(title: String, items: List<T>, action: (T) -> Unit) {
        if (items.isEmpty()) return fail("No results for $title.")
        JBPopupFactory.getInstance()
            .createPopupChooserBuilder(items)
            .setTitle(title)
            .setRenderer(
                object : javax.swing.DefaultListCellRenderer() {
                    override fun getListCellRendererComponent(
                        list: javax.swing.JList<*>?,
                        value: Any?,
                        index: Int,
                        isSelected: Boolean,
                        cellHasFocus: Boolean,
                    ): java.awt.Component {
                        super.getListCellRendererComponent(
                            list,
                            value,
                            index,
                            isSelected,
                            cellHasFocus,
                        )
                        putClientProperty("html.disable", true)
                        border = com.intellij.util.ui.JBUI.Borders.empty(4, 12)
                        val full = value.toString().replace('\n', ' ')
                        text = if (full.length > 88) full.take(85) + "…" else full
                        toolTipText = if (text != full) full else null
                        return this
                    }
                }
            )
            .setNamerForFiltering { it.toString() }
            .setItemChosenCallback { safe { action(it) } }
            .createPopup()
            .showCenteredInCurrentWindow(project)
    }

    fun safe(block: () -> Unit) {
        try {
            block()
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Exception) {
            fail(e.message ?: "Unable to complete Blood action")
        }
    }

    fun show(name: String, content: String, editable: Boolean = false): VirtualFile {
        val body = content.replace("\r\n", "\n").replace('\r', '\n')
        val vf =
            if (name.endsWith(".blood")) LightVirtualFile(name, BloodFileType, body)
            else LightVirtualFile(name, body)
        vf.isWritable = editable
        FileEditorManager.getInstance(project).openFile(vf, true)
        return vf
    }

    fun goto(path: String, line: Int, column: Int = 1) {
        val f = root.resolve(path).canonicalFile
        require(f.toPath().startsWith(File(project.basePath!!).canonicalFile.toPath())) {
            "Location outside project"
        }
        val v =
            LocalFileSystem.getInstance().refreshAndFindFileByIoFile(f)
                ?: error("Cannot locate $path")
        OpenFileDescriptor(project, v, (line - 1).coerceAtLeast(0), (column - 1).coerceAtLeast(0))
            .navigate(true)
    }

    fun cli(
        args: List<String>,
        cwd: File = root,
        online: Boolean = false,
        acceptFailure: Boolean = false,
        done: (String) -> Unit = { show("Blood ${args.first()}.txt", it) },
    ) {
        val owner = project
        require(TrustedProjects.isProjectTrusted(owner)) {
            "Trust this project before running Blood."
        }
        Licensing.problem()?.let { error(it) }
        FileDocumentManager.getInstance().saveAllDocuments()
        val cmd = owner.tools().command(cwd.path, args).withCharset(Charsets.UTF_8)
        if ("rewrite" in args.take(2)) cmd.withEnvironment("BLOOD_TOOLCHAIN", "local")
        if ("wasm32-unknown-unknown" in args && owner.tools().linker.isNotBlank())
            cmd.withEnvironment("BLOOD_WASM_LD", owner.tools().linker)
        if (!online) cmd.withEnvironment("BLOOD_OFFLINE", "1")
        object :
                Task.Backgroundable(
                    owner,
                    "Blood · " +
                        args.filterNot { it.startsWith("-") }.firstOrNull().orEmpty().take(50),
                    true,
                ) {
                var result = ""

                override fun run(indicator: ProgressIndicator) {
                    val r =
                        CapturingProcessHandler(cmd)
                            .runProcessWithProgressIndicator(indicator, 300000)
                    indicator.checkCanceled()
                    check(!r.isTimeout) { "Blood timed out after five minutes" }
                    result = r.stdout.ifBlank { r.stderr }
                    if (r.exitCode != 0 && !acceptFailure)
                        error(
                            (r.stderr + "\n" + r.stdout)
                                .trim()
                                .ifBlank { "Blood exited with code ${r.exitCode}" }
                                .take(2000)
                        )
                }

                override fun onSuccess() {
                    if (!owner.isDisposed) safe { done(result) }
                }

                override fun onThrowable(error: Throwable) {
                    if (!owner.isDisposed) fail(error.message.orEmpty())
                }
            }
            .queue()
    }

    fun json(vararg args: String, failed: Boolean = false, done: (JsonObject) -> Unit) {
        cli(listOf("--json") + args, acceptFailure = failed) { raw ->
            val obj =
                runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
                    ?: error(raw.ifBlank { "The compiler did not return a report." })
            done(obj)
        }
    }

    fun guide() {
        json("guide", "list") { index ->
            val topics =
                index.rows("topics").associate {
                    it.field("title") + "   ·   " + it.field("summary") to it.field("id")
                }
            choose("Blood Guide", topics.keys.toList()) { label ->
                json("guide", topics.getValue(label)) {
                    show("Blood " + it.field("topic") + ".md", it.field("text"))
                }
            }
        }
    }
}

internal typealias BloodCommand = BloodContext.() -> Unit

internal class BloodTool(label: String, private val command: BloodCommand) :
    DumbAwareAction(label) {
    override fun actionPerformed(e: AnActionEvent) {
        val ctx =
            BloodContext(
                e.project ?: return,
                e.getData(CommonDataKeys.EDITOR),
                e.getData(CommonDataKeys.VIRTUAL_FILE),
            )
        ctx.safe { command(ctx) }
    }
}

class BloodMenu : DefaultActionGroup(), DumbAware {
    init {
        add(BloodTool("Scratch Files and Examples…", BloodContext::playground))
        add(
            DefaultActionGroup("Code", true).apply {
                add(BloodTool("Generate Blood Code…", BloodContext::generate))
                add(BloodTool("Show Generated Code…", BloodContext::expandAtCaret))
                add(BloodTool("Find Compiler Usages…", BloodContext::compilerUsages))
                add(BloodTool("Ownership and Borrows…", BloodContext::ownership))
                add(BloodTool("Typed Effects…", BloodContext::effects))
                add(BloodTool("Refinement Constraints…", BloodContext::refinements))
            }
        )
        add(
            DefaultActionGroup("Testing", true).apply {
                add(BloodTool("Property Tests and Replay…", BloodContext::propertyRuns))
                add(BloodTool("Verification Explorer…", BloodContext::verification))
                add(BloodTool("VM Execution Timeline…", BloodContext::concurrency))
                add(BloodTool("Compilation and Test Impact…", BloodContext::impact))
            }
        )
        add(
            DefaultActionGroup("Projects", true).apply {
                add(BloodTool("Manage Packages…") { packages() })
                add(BloodTool("Dependencies and Capabilities…", BloodContext::dependencies))
                add(BloodTool("Migrate Compiler Version…", BloodContext::upgrade))
            }
        )
        add(
            DefaultActionGroup("Performance", true).apply {
                add(BloodTool("Benchmarks…", BloodContext::benchmarks))
                add(BloodTool("Profile Package…", BloodContext::profile))
                add(BloodTool("Inspect Assembly…", BloodContext::assembly))
            }
        )
        add(
            DefaultActionGroup("Applications", true).apply {
                add(BloodTool("UI Component Gallery…", BloodContext::gallery))
                add(BloodTool("HTTP Services…", BloodContext::http))
                add(BloodTool("Run Terminal UI", BloodContext::terminal))
                add(BloodTool("WebAssembly…", BloodContext::wasm))
                add(BloodTool("C Interoperability…", BloodContext::ffi))
            }
        )
        add(BloodTool("Language Guide…", BloodContext::guide))
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project?.basePath != null
    }
}

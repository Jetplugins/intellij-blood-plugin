package dev.jetplugins.blood

import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.event.*
import com.intellij.openapi.fileEditor.*
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.progress.*
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.*
import com.intellij.openapi.util.*
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.*
import com.intellij.ui.jcef.*
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.beans.PropertyChangeListener
import java.io.File
import javax.swing.*

internal val uiSizes = listOf("Fit", "390 × 844", "768 × 1024", "1280 × 800")

class UiPane(private val project: Project, private val source: VirtualFile) :
    UserDataHolderBase(), FileEditor {
    private val componentPanel = JPanel(BorderLayout())
    private val center = JPanel(BorderLayout())
    private val idle = JBLabel("Run to interact with the Blood UI", SwingConstants.CENTER)
    private val status = JBLabel("Select Run to start a preview")
    private val output =
        JBTextArea().apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            rows = 5
        }
    private val log = JBScrollPane(output).apply { isVisible = false }
    private val monitor = JPanel(BorderLayout())
    private val settings = project.tools()
    private val size =
        ComboBox(uiSizes.toTypedArray()).apply {
            isEditable = true
            selectedItem = settings.viewport
            accessibleContext.accessibleName = "Preview viewport"
            setPrototypeDisplayValue("1280 × 1024")
        }
    private val variants =
        ComboBox<UiVariant>().apply { accessibleContext.accessibleName = "Preview variant" }
    private val run = JButton("Run", AllIcons.Actions.Execute)
    private val stopButton = button("Stop preview", AllIcons.Actions.Suspend) { stop() }
    private val camera = button("Save preview PNG", AllIcons.Actions.Dump) { capture() }
    private val native =
        button("Run package in a native window", AllIcons.Actions.RunAll) { native() }
    private val jump = button("Go to build error", AllIcons.Actions.EditSource) { jump() }
    private val overrides = mutableMapOf<PairKey, String>()

    private data class PairKey(val model: String, val variant: String)

    private var siblings = listOf<String>()
    private val extras = linkedMapOf<String, () -> Unit>()
    private val ctx = BloodContext(project, null, source)

    private fun more() {
        val available =
            extras.keys.filter {
                browser != null || it.startsWith("Include") || it.startsWith("Edit")
            }
        ctx.choose("Preview Tools", available) { extras.getValue(it)() }
    }

    private var target: UiTarget? = null
    private var buildStamp = -1L
    private var lastResources: Map<String, ByteArray>? = null
    private var browser: JBCefBrowser? = null
    private var host: PreviewHost? = null
    private var task: ProgressIndicator? = null
    private var generation = 0
    @Volatile private var closed = false
    private val document = FileDocumentManager.getInstance().getDocument(source)!!
    private var updating = false
    private var active = false

    private fun button(label: String, icon: Icon, action: () -> Unit) =
        JButton(icon).apply {
            preferredSize = JBUI.size(31, 28)
            minimumSize = preferredSize
            toolTipText = label
            accessibleContext.accessibleName = label
            addActionListener { action() }
        }

    init {
        extras["Edit initial state…"] = {
            val t = target ?: error("Start the preview first.")
            val variant = variants.selectedItem as? UiVariant
            val key = PairKey(t.model, variant?.name.orEmpty())
            ctx.ask(
                    "Initial model expression · clear to restore the catalog",
                    overrides[key] ?: variant?.initial?.ifBlank { null } ?: t.model + " {}",
                )
                ?.let { initial ->
                    if (initial.isBlank()) overrides.remove(key) else overrides[key] = initial
                    start(t.offset, true)
                }
        }
        extras["Pick a control…"] = { inspect(true) }
        extras["Inspect layout and accessibility…"] = { inspect() }
        extras["Pause animation"] = { setPaused(true) }
        extras["Resume animation"] = { setPaused(false) }
        extras["Compare viewport sizes…"] = { compareSizes() }
        extras["Save visual baseline"] = { compareImage(true) }
        extras["Compare to baseline…"] = { compareImage(false) }
        extras["Compare light and dark themes…"] = { themes() }
        extras["Include sibling files…"] = {
            ctx.ask(
                    "Saved helper files in this directory, separated by commas",
                    siblings.joinToString(),
                )
                ?.let { input ->
                    siblings =
                        input.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    start(target?.offset ?: 0, true)
                }
        }
        run.addActionListener { start(target?.offset ?: 0) }
        stopButton.isEnabled = false
        camera.isEnabled = false
        jump.isVisible = false
        val toolbar = JPanel(BorderLayout())
        val row = JPanel(java.awt.GridBagLayout())
        row.border = JBUI.Borders.empty(3, 4)
        listOf(
                run,
                stopButton,
                size,
                camera,
                button("Preview tools", AllIcons.Actions.More) { more() },
                native,
                button("UI preview settings", AllIcons.General.Settings) {
                    ShowSettingsUtil.getInstance()
                        .showSettingsDialog(project, UiPreviewSettings::class.java)
                },
            )
            .forEach { item ->
                row.add(
                    item,
                    java.awt.GridBagConstraints().apply {
                        weightx = if (item === size) 1.0 else 0.0
                        fill = java.awt.GridBagConstraints.HORIZONTAL
                        insets = JBUI.insets(0, 1)
                    },
                )
            }
        size.minimumSize = JBUI.size(62, 28)
        variants.border = JBUI.Borders.empty(0, 4, 3, 4)
        toolbar.add(row, BorderLayout.NORTH)
        toolbar.add(variants, BorderLayout.SOUTH)
        variants.isVisible = false
        variants.addActionListener {
            if (!updating && variants.selectedItem != null) {
                updating = true
                try {
                    size.selectedItem = (variants.selectedItem as UiVariant).size
                } finally {
                    updating = false
                }
                start(target?.offset ?: 0, true)
            }
        }
        size.addActionListener {
            if (!updating && active && task == null)
                ctx.safe {
                    val web = browser?.cefBrowser
                    val selected = size.selectedItem.toString()
                    val dims = viewport(selected)
                    if (web == null) start(target?.offset ?: 0, true)
                    else {
                        val width = dims?.let { "${it.first}px" } ?: "100%"
                        val height = dims?.let { "${it.second}px" } ?: "100%"
                        web.executeJavaScript(
                            "surfaceEl.style.width='$width';surfaceEl.style.height='$height';fit();",
                            web.url,
                            0,
                        )
                        settings.viewport = selected
                    }
                }
        }
        componentPanel.add(toolbar, BorderLayout.NORTH)
        componentPanel.add(center, BorderLayout.CENTER)
        componentPanel.minimumSize = java.awt.Dimension(0, 0)
        status.border = JBUI.Borders.empty(6, 10)
        val footer = JPanel(BorderLayout())
        footer.add(status)
        footer.add(jump, BorderLayout.EAST)
        monitor.add(log)
        monitor.add(footer, BorderLayout.SOUTH)
        componentPanel.add(monitor, BorderLayout.SOUTH)
        native.isVisible = uiTargets(document.text).any { it.native }
        empty()
        document.addDocumentListener(
            object : DocumentListener {
                override fun documentChanged(event: DocumentEvent) {
                    if (active) status.text = "Source changed · Rebuild to update"
                }
            },
            this,
        )
        ApplicationManager.getApplication()
            .messageBus
            .connect(this)
            .subscribe(
                FileDocumentManagerListener.TOPIC,
                object : FileDocumentManagerListener {
                    override fun beforeDocumentSaving(doc: Document) {
                        if (
                            active &&
                                settings.onSave &&
                                (doc === document ||
                                    FileDocumentManager.getInstance().getFile(doc)?.path ==
                                        project.uiCatalog()?.path)
                        )
                            ApplicationManager.getApplication().invokeLater {
                                if (!closed && active) start(target?.offset ?: 0)
                            }
                    }
                },
            )
    }

    private fun empty() {
        center.removeAll()
        idle.text = "Run to interact with the Blood UI"
        center.add(idle)
        center.revalidate()
        center.repaint()
    }

    private fun problem(reason: String) {
        status.text =
            if (host != null) "Build failed · Showing previous preview" else "Preview unavailable"
        size.isEnabled = true
        idle.text = "Check the build output below"
        output.text = reason
        output.caretPosition = 0
        log.isVisible = true
        jump.isVisible = reason.contains("view.blood")
    }

    private fun jump() {
        val line =
            Regex("""view\.blood:(\d+)""").find(output.text)?.groupValues?.get(1)?.toIntOrNull()
                ?: 1
        OpenFileDescriptor(project, source, line - 1, 0).navigate(true)
    }

    private fun native() {
        if (!TrustedProjects.isProjectTrusted(project))
            return problem("Trust this project to run its package.")
        val config =
            com.intellij.execution.RunManager.getInstance(project)
                .createConfiguration(
                    "Blood UI · ${source.nameWithoutExtension}",
                    RunType().configurationFactories.single(),
                )
        (config.configuration as BloodRun).workingDirectory =
            generateSequence(source.parent) { it.parent }
                .firstOrNull { it.findChild("package.blood") != null }
                ?.path ?: source.parent.path
        com.intellij.execution.ProgramRunnerUtil.executeConfiguration(
            config,
            com.intellij.execution.executors.DefaultRunExecutor.getRunExecutorInstance(),
        )
    }

    fun start(offset: Int, keepSize: Boolean = false) {
        if (closed) return
        task?.cancel()
        task = null
        val id = ++generation
        if (!settings.previews)
            return problem("Enable UI previews in Settings → Blood → UI Previews.")
        if (!TrustedProjects.isProjectTrusted(project))
            return problem("Trust this project before running preview code.")
        Licensing.problem()?.let {
            return problem(it)
        }
        if (!JBCefApp.isSupported())
            return problem("Use a JetBrains Runtime with JCEF or launch the native package.")
        val text = document.text
        val targets = uiTargets(text)
        val chosen =
            targets.minByOrNull { kotlin.math.abs(it.offset - offset) }
                ?: return problem("No compatible UI entry point found.")
        native.isVisible = chosen.native
        val old = if (target?.model == chosen.model) variants.selectedItem as? UiVariant else null
        target = chosen
        val dims: kotlin.Pair<Int, Int>?
        val initial: String
        try {
            updating = true
            val catalog =
                project
                    .uiCatalog()
                    ?.takeIf { it.isFile }
                    ?.let {
                        require(it.length() <= 256 * 1024) { "Preview catalog exceeds 256 KiB" }
                        it.readText()
                    }
                    .orEmpty()
            val choices = uiVariants(catalog, project.relativeUi(source), chosen.model)
            variants.model = DefaultComboBoxModel(choices.toTypedArray())
            variants.isVisible = choices.isNotEmpty()
            choices.find { it.name == old?.name }?.let { variants.selectedItem = it }
            val selected = variants.selectedItem as? UiVariant
            if (!keepSize && selected != null && selected != old) size.selectedItem = selected.size
            initial =
                overrides[PairKey(chosen.model, selected?.name.orEmpty())]
                    ?: selected?.initial.orEmpty()
            dims = viewport(size.selectedItem.toString())
        } catch (e: Exception) {
            return problem(e.message ?: "Invalid preview configuration")
        } finally {
            updating = false
        }
        val stamp = document.modificationStamp
        active = true
        stopButton.isEnabled = true
        run.text = "Rebuild"
        log.isVisible = false
        jump.isVisible = false
        idle.text = "Compiling Blood UI…"
        size.isEnabled = false
        status.text = "Building ${chosen.model}…"
        val includes = siblings
        val progress = ProgressIndicatorBase()
        task = progress
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching {
                PreviewBuild.build(
                    settings.binary(),
                    settings.linker,
                    text,
                    chosen,
                    initial,
                    settings.canvas,
                    helpers(File(source.path), text, includes),
                ) {
                    progress.checkCanceled()
                }
            }
            ApplicationManager.getApplication().invokeLater {
                if (closed || generation != id) return@invokeLater
                task = null
                size.isEnabled = true
                try {
                    val next = PreviewHost(result.getOrThrow(), dims)
                    val web =
                        try {
                            browser ?: createBrowser()
                        } catch (e: Throwable) {
                            next.close()
                            throw e
                        }
                    host?.close()
                    host = next
                    buildStamp = stamp
                    lastResources = result.getOrThrow()
                    web.loadURL(next.url)
                    camera.isEnabled = true
                    status.text =
                        if (document.modificationStamp != stamp)
                            "Source changed · Rebuild to update"
                        else "Starting ${chosen.model}…"
                } catch (e: Exception) {
                    problem(e.message ?: "Build failed")
                }
            }
        }
    }

    private fun createBrowser(): JBCefBrowser {
        val web = JBCefBrowser()
        browser = web
        web.component.accessibleContext.accessibleName = "Interactive Blood preview"
        web.jbCefClient.addDisplayHandler(
            object : org.cef.handler.CefDisplayHandlerAdapter() {
                override fun onTitleChange(b: org.cef.browser.CefBrowser, title: String) {
                    if (title.startsWith("Blood /") || title.startsWith("Preview "))
                        ApplicationManager.getApplication().invokeLater {
                            if (
                                !closed &&
                                    browser === web &&
                                    task == null &&
                                    !status.text.startsWith("Source changed")
                            )
                                status.text = title
                        }
                }
            },
            web.cefBrowser,
        )
        center.removeAll()
        center.add(web.component)
        center.revalidate()
        center.repaint()
        return web
    }

    private fun capture() {
        val client = browser?.cefBrowser?.devToolsClient ?: return
        val dir = File(project.basePath ?: return)
        val file = File(dir, "${source.nameWithoutExtension}-${System.currentTimeMillis()}.png")
        client
            .executeDevToolsMethod(
                "Page.captureScreenshot",
                "{\"format\":\"png\",\"fromSurface\":true}",
            )
            .orTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .thenAcceptAsync { json ->
                val bytes =
                    java.util.Base64.getDecoder()
                        .decode(
                            com.google.gson.JsonParser.parseString(json)
                                .asJsonObject["data"]
                                .asString
                        )
                java.nio.file.Files.write(
                    file.toPath(),
                    bytes,
                    java.nio.file.StandardOpenOption.CREATE_NEW,
                )
                com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshIoFiles(listOf(file))
            }
            .whenComplete { _, e ->
                ApplicationManager.getApplication().invokeLater {
                    if (!closed)
                        status.text =
                            if (e == null) "Saved ${file.name}" else "Capture failed · ${e.message}"
                }
            }
    }

    private fun setPaused(paused: Boolean) {
        val client = browser?.cefBrowser?.devToolsClient ?: error("Start the preview first.")
        client.executeDevToolsMethod(
            "Emulation.setVirtualTimePolicy",
            if (paused) """{"policy":"pause"}""" else """{"policy":"advance"}""",
        )
        status.text = if (paused) "Preview clock paused" else "Preview clock resumed"
    }

    private fun inspect(pick: Boolean = false) {
        val web = browser ?: error("Start the preview first.")
        val version = generation
        if (pick) status.text = "Click a control · Esc to cancel"
        val expression = controlQuery(pick)
        val payload =
            com.google.gson
                .Gson()
                .toJson(
                    mapOf(
                        "expression" to expression,
                        "returnByValue" to true,
                        "awaitPromise" to true,
                    )
                )
        web.cefBrowser.devToolsClient
            .executeDevToolsMethod("Runtime.evaluate", payload)
            .whenComplete { result, ex ->
                ApplicationManager.getApplication().invokeLater {
                    if (closed || web !== browser || version != generation) return@invokeLater
                    ctx.safe {
                        if (ex != null) error(ex.message.orEmpty())
                        val raw =
                            com.google.gson.JsonParser.parseString(result)
                                .asJsonObject
                                .getAsJsonObject("result")
                                .field("value")
                        if (raw == "null") {
                            status.text = "Selection canceled"
                            return@safe
                        }
                        val list =
                            com.google.gson.JsonParser.parseString(raw).asJsonArray.map {
                                it.asJsonObject
                            }
                        if (list.isEmpty()) {
                            status.text = "No accessible control found"
                            return@safe
                        }
                        val rows = list.associateBy { n ->
                            n.field("label").ifBlank { "Missing label" } +
                                "   ·   " +
                                n.field("role") +
                                "   ·   " +
                                n.field("bounds") +
                                "    #" +
                                n.field("id")
                        }
                        fun select(label: String) {
                            val node = rows.getValue(label)
                            val id = node.field("id")
                            require(id.matches(Regex("[a-fA-F0-9]+")))
                            web.cefBrowser.executeJavaScript(
                                "document.querySelector('[data-id=\"$id\"]')?.animate([{outline:'3px solid #ffaf28'},{outline:'3px solid transparent'}],3000)",
                                web.cefBrowser.url,
                                0,
                            )
                            val name = node.field("label")
                            val range = labelRange(document.text, name)
                            if (range != null) {
                                val at = range.first
                                val ed =
                                    FileEditorManager.getInstance(project)
                                        .getAllEditors(source)
                                        .filterIsInstance<UiSplit>()
                                        .firstOrNull()
                                        ?.textEditor
                                        ?.editor
                                ed?.caretModel?.moveToOffset(at)
                                ed?.scrollingModel?.scrollToCaret(
                                    com.intellij.openapi.editor.ScrollType.CENTER
                                )
                            }
                            status.text =
                                "Tab index " +
                                    node.field("tab") +
                                    " · Disabled " +
                                    node.field("disabled") +
                                    " · " +
                                    label
                            val stamp = document.modificationStamp
                            val value =
                                ctx.controlProperties(
                                    node,
                                    range != null && stamp == buildStamp && document.isWritable,
                                )
                            if (value != null && range != null) {
                                require(document.modificationStamp == stamp) {
                                    "The source has changed. Pick the control again."
                                }
                                com.intellij.openapi.command.WriteCommandAction
                                    .runWriteCommandAction(
                                        project,
                                        "Update Preview Label",
                                        null,
                                        Runnable {
                                            document.replaceString(
                                                range.first,
                                                range.last + 1,
                                                value,
                                            )
                                        },
                                    )
                            }
                        }
                        if (pick) select(rows.keys.first())
                        else
                            ctx.choose(
                                "Controls · x, y, width, height",
                                rows.keys.toList(),
                                ::select,
                            )
                    }
                }
            }
    }

    private fun compareSizes(themes: Map<String, Map<String, ByteArray>>? = null) {
        val data = lastResources ?: error("Start a preview first.")
        object : DialogWrapper(project) {
                init {
                    title = if (themes == null) "Responsive Preview" else "Theme Comparison"
                    init()
                }

                override fun createActions(): Array<javax.swing.Action> = arrayOf(okAction)

                override fun createCenterPanel() =
                    JPanel(java.awt.GridLayout(1, 0, JBUI.scale(8), 0)).apply {
                        preferredSize = JBUI.size(1050, 580)
                        for (label in themes?.keys ?: uiSizes.drop(1)) {
                            val server =
                                PreviewHost(
                                    themes?.get(label) ?: data,
                                    if (themes == null) viewport(label) else null,
                                )
                            Disposer.register(
                                disposable,
                                com.intellij.openapi.Disposable { server.close() },
                            )
                            val web = JBCefBrowser()
                            Disposer.register(disposable, web)
                            add(
                                JPanel(BorderLayout()).apply {
                                    add(JBLabel(label, SwingConstants.CENTER), BorderLayout.NORTH)
                                    add(web.component)
                                }
                            )
                            web.loadURL(server.url)
                        }
                    }
            }
            .show()
    }

    private fun compareImage(save: Boolean) {
        val web = browser ?: error("Start the preview first.")
        val id =
            java.util.UUID.nameUUIDFromBytes(
                (project.relativeUi(source) + "|" + variants.selectedItem + "|" + size.selectedItem)
                    .toByteArray()
            )
        val file =
            File(
                com.intellij.openapi.application.PathManager.getSystemPath(),
                "blood/screens/${project.locationHash}/$id.png",
            )
        if (
            save &&
                file.exists() &&
                !ctx.confirm("Replace the reference for this variant and viewport?", "Replace")
        )
            return
        if (!save && !file.exists()) error("Save a baseline for this variant and size first.")
        web.cefBrowser.devToolsClient
            .executeDevToolsMethod(
                "Page.captureScreenshot",
                """{"format":"png","fromSurface":true}""",
            )
            .thenApplyAsync { response ->
                val bytes =
                    java.util.Base64.getDecoder()
                        .decode(
                            com.google.gson.JsonParser.parseString(response)
                                .asJsonObject
                                .field("data")
                        )
                if (save) {
                    file.parentFile.mkdirs()
                    file.writeBytes(bytes)
                    null
                } else {
                    val current = javax.imageio.ImageIO.read(bytes.inputStream())
                    val reference = javax.imageio.ImageIO.read(file)
                    val (count, mask) = pixelChanges(reference, current)
                    listOf(reference, current, mask) to count
                }
            }
            .whenComplete { result, error ->
                ApplicationManager.getApplication().invokeLater {
                    if (!closed && browser === web)
                        when {
                            error != null -> ctx.fail(error.message.orEmpty())
                            result == null -> status.text = "Reference saved"
                            else -> ctx.imageReview(result.first, result.second)
                        }
                }
            }
    }

    private fun themes() {
        val chosen = target ?: error("Start the preview first.")
        val raw = document.text
        require(themeSource(raw, true) != themeSource(raw, false)) {
            "This view does not use ui.Theme.light() or ui.Theme.dark()."
        }
        val variant = variants.selectedItem as? UiVariant
        val initial =
            overrides[PairKey(chosen.model, variant?.name.orEmpty())] ?: variant?.initial.orEmpty()
        val includes = siblings
        val panelOwner = project
        val id = generation
        require(TrustedProjects.isProjectTrusted(panelOwner))
        Licensing.problem()?.let { error(it) }
        object : Task.Backgroundable(panelOwner, "Building UI themes", true) {
                val compiled = linkedMapOf<String, Map<String, ByteArray>>()

                override fun run(indicator: ProgressIndicator) {
                    val files = helpers(File(source.path), raw, includes)
                    for (label in listOf("Light", "Dark")) {
                        indicator.text = label
                        val light = label == "Light"
                        compiled[label] =
                            PreviewBuild.build(
                                settings.binary(),
                                settings.linker,
                                themeSource(raw, light),
                                chosen,
                                initial,
                                settings.canvas,
                                files.mapValues { themeSource(it.value, light) },
                            ) {
                                indicator.checkCanceled()
                            }
                    }
                }

                override fun onSuccess() {
                    if (!closed && id == generation) compareSizes(compiled)
                }

                override fun onThrowable(error: Throwable) {
                    if (!closed) ctx.fail(error.message.orEmpty())
                }
            }
            .queue()
    }

    fun stop() {
        active = false
        size.isEnabled = true
        generation++
        task?.cancel()
        task = null
        host?.close()
        lastResources = null
        host = null
        browser?.let { Disposer.dispose(it) }
        browser = null
        stopButton.isEnabled = false
        camera.isEnabled = false
        log.isVisible = false
        jump.isVisible = false
        status.text = "Preview stopped"
        run.text = "Run"
        empty()
    }

    override fun getComponent() = componentPanel

    override fun getPreferredFocusedComponent() = run

    override fun getName() = "Blood UI"

    override fun getFile() = source

    override fun setState(state: FileEditorState) {}

    override fun isModified() = false

    override fun isValid() = source.isValid

    override fun addPropertyChangeListener(listener: PropertyChangeListener) {}

    override fun removePropertyChangeListener(listener: PropertyChangeListener) {}

    override fun dispose() {
        closed = true
        stop()
    }
}

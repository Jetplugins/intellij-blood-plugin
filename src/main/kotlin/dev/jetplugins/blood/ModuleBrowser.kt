package dev.jetplugins.blood

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.*
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.Disposer
import com.intellij.ui.JBColor
import com.intellij.ui.jcef.*
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.io.File

internal fun moduleResources(root: File, module: File): Map<String, ByteArray> {
    val local = module.canonicalFile
    require(
        local.toPath().startsWith(root.canonicalFile.toPath()) &&
            local.extension == "wasm" &&
            local.isFile &&
            local.length() in 8..16_777_216
    ) {
        "Choose a .wasm module up to 16 MiB inside the package."
    }
    val bytes = local.inputStream().use { it.readNBytes(16_777_217) }
    require(bytes.size <= 16_777_216 && bytes.take(4) == listOf<Byte>(0, 97, 115, 109)) {
        "Invalid WebAssembly module."
    }
    return listOf("host.js", "runner.js").associateWith { name ->
        requireNotNull(PreviewHost::class.java.getResourceAsStream("/wasm/$name")).use {
            it.readBytes()
        }
    } + ("module.wasm" to bytes)
}

internal fun BloodContext.browseModule(module: File) {
    require(TrustedProjects.isProjectTrusted(project)) {
        "Trust the project before running a module."
    }
    require(JBCefApp.isSupported()) { "The embedded browser requires JetBrains Runtime with JCEF." }
    val owner = project
    ApplicationManager.getApplication().executeOnPooledThread {
        val result = runCatching { moduleResources(root, module) }
        ApplicationManager.getApplication().invokeLater {
            if (owner.isDisposed) return@invokeLater
            safe {
                val data = result.getOrThrow()
                fun hex(c: java.awt.Color) = "#%06x".format(c.rgb and 0xffffff)
                val script =
                    String(data.getValue("host.js"), Charsets.UTF_8)
                        .replace("__THEME__", if (JBColor.isBright()) "light" else "dark")
                        .replace("__PANEL__", hex(UIUtil.getPanelBackground()))
                        .replace("__FIELD__", hex(UIUtil.getTextFieldBackground()))
                        .replace("__TEXT__", hex(UIUtil.getLabelForeground()))
                        .replace("__BORDER__", hex(JBColor.border()))
                PreviewHost(data + ("host.js" to script.toByteArray()), null).use { host ->
                    object : DialogWrapper(owner, true) {
                            private val web = JBCefBrowser()

                            init {
                                title = "WebAssembly · " + module.name
                                Disposer.register(disposable, web)
                                web.component.accessibleContext.accessibleName =
                                    "WebAssembly console"
                                setOKButtonText("Close")
                                init()
                                web.loadURL(host.url)
                            }

                            override fun createActions() = arrayOf(okAction)

                            override fun createCenterPanel() =
                                web.component.apply { preferredSize = JBUI.size(730, 470) }

                            override fun getPreferredFocusedComponent() = web.component
                        }
                        .show()
                }
            }
        }
    }
}

class ModuleAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val f = e.getData(CommonDataKeys.VIRTUAL_FILE)
        e.presentation.isEnabledAndVisible =
            e.project != null && f?.extension in setOf("blood", "wasm")
    }

    override fun actionPerformed(e: AnActionEvent) {
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val ctx = BloodContext(e.project ?: return, null, file)
        ctx.safe {
            val module =
                if (file.extension == "wasm") File(file.path) else ctx.root.resolve("app.wasm")
            ctx.browseModule(module)
        }
    }
}

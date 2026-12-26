package dev.jetplugins.blood

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.application.*
import com.intellij.openapi.components.*
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.progress.*
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.*
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.dsl.builder.*
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.io.*
import com.intellij.util.xmlb.XmlSerializerUtil
import com.redhat.devtools.lsp4ij.*
import com.redhat.devtools.lsp4ij.server.*
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

val executableName
    get() = if (SystemInfo.isWindows) "blood.exe" else "blood"
const val release = "0.0.23"
val managed
    get() = File(PathManager.getSystemPath(), "blood/toolchains/$release")

fun detect(): String {
    val dirs =
        listOf(managed, File(System.getProperty("user.home"), ".blood/bin")) +
            System.getenv("PATH")
                .orEmpty()
                .split(File.pathSeparator)
                .filter { it.isNotBlank() }
                .map(::File)
    return dirs
        .map { File(it, executableName) }
        .firstOrNull { it.isFile && it.canExecute() }
        ?.absolutePath
        .orEmpty()
}

@State(name = "BloodSettings", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
@Service(Service.Level.PROJECT)
class Settings : PersistentStateComponent<Settings> {
    var compiler = ""
    var server = true
    var lint = false
    var serverArgs = ""
    var adapter = ""
    var summaries = true
    var external = false
    var formatter = ""
    var formatArgs = ""

    override fun getState() = this

    override fun loadState(state: Settings) = XmlSerializerUtil.copyBean(state, this)

    fun binary() = compiler.ifBlank { detect() }

    fun command(cwd: String?, args: List<String>) =
        GeneralCommandLine(listOf(binary()) + args)
            .withWorkDirectory(cwd)
            .withEnvironment("BLOOD_TOOLCHAIN_AUTO", "0")
}

fun Project.tools() = service<Settings>()

class BloodServer : LanguageServerFactory, LanguageServerEnablementSupport {
    override fun isEnabled(project: Project) =
        project.tools().server &&
            File(project.tools().binary()).isFile &&
            com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project)

    override fun setEnabled(enabled: Boolean, project: Project) {
        project.tools().server = enabled
    }

    override fun createConnectionProvider(project: Project): StreamConnectionProvider =
        object : OSProcessStreamConnectionProvider() {
            init {
                val s = project.tools()
                setCommandLine(
                    s.command(
                        project.basePath,
                        listOf("lsp") + ParametersListUtil.parse(s.serverArgs),
                    )
                )
            }
        }
}

object Installer {
    fun install(indicator: ProgressIndicator): File =
        installInto(indicator, managed) { archive ->
            HttpRequests.request(
                    "https://github.com/anomalyco/blood/releases/download/v$release/${archive.name}"
                )
                .connect { it.saveToFile(archive, indicator) }
        }

    internal fun installInto(
        indicator: ProgressIndicator,
        directory: File,
        download: (File) -> Unit,
    ): File {
        val os =
            when {
                SystemInfo.isMac -> "macos"
                SystemInfo.isWindows -> "windows"
                SystemInfo.isLinux -> "linux"
                else -> error("Unsupported OS")
            }
        val arch =
            when (System.getProperty("os.arch")) {
                "aarch64",
                "arm64" -> "arm64"
                "x86_64",
                "amd64" -> "x86_64"
                else -> error("Unsupported architecture")
            }
        val name = "blood-$release-$os-$arch" + if (SystemInfo.isWindows) ".zip" else ".tar.gz"
        val sha =
            javaClass.getResourceAsStream("/checksums.txt")!!.bufferedReader().useLines { lines ->
                lines.firstOrNull { it.endsWith("  $name") }?.substringBefore(' ')
            } ?: error("No official build for $os $arch")
        val target = File(directory, executableName)
        if (target.isFile) return target
        val root = directory.parentFile.toPath()
        Files.createDirectories(root)
        val tmp = Files.createTempDirectory(root, "install-").toFile()
        try {
            val archive = File(tmp, name)
            indicator.checkCanceled()
            download(archive)
            indicator.checkCanceled()
            val digest = MessageDigest.getInstance("SHA-256")
            archive.inputStream().use { input ->
                val bytes = ByteArray(65536)
                while (true) {
                    indicator.checkCanceled()
                    val count = input.read(bytes)
                    if (count < 0) break
                    digest.update(bytes, 0, count)
                }
            }
            check(java.util.HexFormat.of().formatHex(digest.digest()) == sha) {
                "Incorrect checksum for $name"
            }
            indicator.text = "Extracting Blood $release"
            val folder = File(tmp, "bin")
            val extractor =
                if (SystemInfo.isWindows) Decompressor.Zip(archive.toPath())
                else Decompressor.Tar(archive.toPath())
            extractor.extract(folder.toPath())
            val bin = File(folder, executableName)
            check(bin.isFile && (SystemInfo.isWindows || bin.setExecutable(true))) {
                "Compiler missing in archive"
            }
            indicator.checkCanceled()
            Files.move(folder.toPath(), directory.toPath())
            return target
        } finally {
            tmp.deleteRecursively()
        }
    }
}

class Toolchains(private val project: Project) : BoundConfigurable("Blood") {
    private val s = project.tools()

    override fun createPanel() = panel {
        group("Toolchain") {
            val path = TextFieldWithBrowseButton()
            path.textField.accessibleContext.accessibleName = "Blood executable"
            path.textField.document.addDocumentListener(
                object : com.intellij.ui.DocumentAdapter() {
                    override fun textChanged(e: javax.swing.event.DocumentEvent) {
                        path.textField.toolTipText = path.text.takeIf { it.isNotBlank() }
                    }
                }
            )
            path.addBrowseFolderListener(
                project,
                com.intellij.openapi.fileChooser.FileChooserDescriptor(
                    true,
                    false,
                    false,
                    false,
                    false,
                    false,
                ),
            )
            row("Blood executable:") {
                cell(path).bindText(s::compiler).align(AlignX.FILL).resizableColumn()
            }
            row {
                    button("Detect") {
                        val found = detect()
                        if (found.isNotEmpty()) path.text = found
                        else
                            Messages.showInfoMessage(
                                project,
                                "Choose the blood executable or install the official toolchain.",
                                "Blood Not Found",
                            )
                    }
                    button("Install Blood $release…") {
                        object : Task.Backgroundable(project, "Installing Blood", true) {
                                lateinit var binary: File

                                override fun run(indicator: ProgressIndicator) {
                                    binary = Installer.install(indicator)
                                }

                                override fun onSuccess() {
                                    path.text = binary.absolutePath
                                }

                                override fun onThrowable(error: Throwable) {
                                    Messages.showErrorDialog(
                                        project,
                                        error.message.orEmpty(),
                                        "Installation Failed",
                                    )
                                }
                            }
                            .queue()
                    }
                }
                .rowComment(
                    "Leave the path empty to use the detected installation. Project version pins are respected."
                )
        }
        group("Language server") {
            lateinit var enabled: Cell<javax.swing.JCheckBox>
            row { enabled = checkBox("Use the Blood language server").bindSelected(s::server) }
            row("Additional arguments:") {
                    textField()
                        .applyToComponent {
                            accessibleContext.accessibleName = "Language server arguments"
                        }
                        .bindText(s::serverArgs)
                        .align(AlignX.FILL)
                }
                .enabledIf(enabled.selected)
            row { checkBox("Run blood lint on saved files").bindSelected(s::lint) }
        }
        group("Debugging") {
            row { checkBox("Show Blood 0.0.23 values in LLDB").bindSelected(s::summaries) }
            row("LLDB DAP executable:") {
                textFieldWithBrowseButton(project = project)
                    .applyToComponent {
                        textField.accessibleContext.accessibleName = "LLDB DAP executable"
                    }
                    .bindText(s::adapter)
                    .align(AlignX.FILL)
            }
        }
        group("Formatting") {
            lateinit var external: Cell<javax.swing.JCheckBox>
            row { external = checkBox("Use an external formatter").bindSelected(s::external) }
            row("Executable:") {
                    textFieldWithBrowseButton(project = project)
                        .applyToComponent {
                            textField.accessibleContext.accessibleName = "Formatter executable"
                        }
                        .bindText(s::formatter)
                        .align(AlignX.FILL)
                }
                .enabledIf(external.selected)
            row("Arguments:") {
                    textField()
                        .applyToComponent {
                            accessibleContext.accessibleName = "Formatter arguments"
                        }
                        .bindText(s::formatArgs)
                        .align(AlignX.FILL)
                }
                .enabledIf(external.selected)
                .rowComment(
                    "The formatter must read from standard input and write to standard output."
                )
        }
    }

    override fun apply() {
        super.apply()
        val manager = LanguageServerManager.getInstance(project)
        manager.stop("blood-lsp", LanguageServerManager.StopOptions().setWillDisable(false))
        if (BloodServer().isEnabled(project))
            manager.start("blood-lsp", LanguageServerManager.StartOptions().setForceRestart(true))
    }
}

class OpenSettings : com.intellij.openapi.project.DumbAwareAction() {
    override fun actionPerformed(e: com.intellij.openapi.actionSystem.AnActionEvent) {
        com.intellij.openapi.options.ShowSettingsUtil.getInstance()
            .showSettingsDialog(e.project, Toolchains::class.java)
    }
}

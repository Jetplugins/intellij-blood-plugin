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
import com.intellij.util.io.*
import com.intellij.util.xmlb.XmlSerializerUtil
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

val executableName
    get() = if (SystemInfo.isWindows) "blood.exe" else "blood"
const val release = "0.0.30"
internal const val previousRelease = "0.0.29"
internal val bundledChecksums = setOf(release, previousRelease)
val managed
    get() = File(PathManager.getSystemPath(), "blood/toolchains/$release")

internal val nixOS by lazy {
    SystemInfo.isLinux &&
        (File("/etc/NIXOS").exists() ||
            try {
                File("/etc/os-release").useLines { lines ->
                    lines.any {
                        it.startsWith("ID=") && it.substringAfter('=').trim('"') == "nixos"
                    }
                }
            } catch (_: java.io.IOException) {
                false
            })
}

internal fun findExecutable(
    name: String,
    path: String,
    installs: List<File> = emptyList(),
    preferPath: Boolean = true,
): File? {
    val dirs =
        path
            .splitToSequence(File.pathSeparatorChar)
            .map { File(if (SystemInfo.isWindows) it.removeSurrounding("\"") else it) }
            .filter { it.isAbsolute }
    val search = if (preferPath) dirs + installs else installs.asSequence() + dirs
    return search.map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }
}

internal fun findBlood(installs: List<File>, path: String, preferPath: Boolean): String =
    findExecutable(executableName, path, installs, preferPath)?.absolutePath.orEmpty()

// The Windows ZIP keeps bin/ and share/blood/ together under the install root.
internal fun managedCompiler(root: File, windows: Boolean = SystemInfo.isWindows): File {
    if (!windows) return root.resolve("blood")
    val legacy = root.resolve("blood.exe")
    return if (legacy.isFile) legacy else root.resolve("bin/blood.exe")
}

fun detect(): String =
    findBlood(
        listOf(
            managedCompiler(managed).parentFile,
            File(System.getProperty("user.home"), ".blood/bin"),
        ) +
            listOf(previousRelease, "0.0.28", "0.0.27", "0.0.26", "0.0.23").map {
                managedCompiler(File(managed.parentFile, it)).parentFile
            },
        System.getenv("PATH").orEmpty(),
        nixOS,
    )

// Resolution and completion ask repeatedly, including when no toolchain is installed.
internal class CompilerLookup(private val scan: () -> String) {
    private var lastScan: Long? = null
    private var result = ""

    @Synchronized
    fun lookup(now: Long = System.nanoTime()): String {
        val last = lastScan
        if (last == null || now - last >= 5_000_000_000L) {
            result = scan()
            lastScan = now
        }
        return result
    }

    @Synchronized
    fun invalidate() {
        lastScan = null
    }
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
    var previews = true
    var onSave = false
    var canvas = false
    var linker = ""
    var viewport = "Fit"
    var external = false
    var formatter = ""
    var formatArgs = ""

    override fun getState() = this

    override fun loadState(state: Settings) = XmlSerializerUtil.copyBean(state, this)

    @Transient internal val discovery = CompilerLookup(::detect)

    fun binary() = compiler.ifBlank { discovery.lookup() }

    internal fun serverConfiguration() = if (server) compiler to serverArgs else null

    fun command(cwd: String?, args: List<String>, executable: String = binary()) =
        GeneralCommandLine(listOf(executable) + args)
            .withWorkDirectory(cwd)
            .withEnvironment("BLOOD_TOOLCHAIN_AUTO", "0")
}

fun Project.tools() = service<Settings>()

internal fun toolchainPin(manifest: String): String? {
    val lexer = BloodLexer().apply { start(manifest) }
    var depth = 0
    var state = 0
    while (lexer.tokenType != null) {
        val token = lexer.tokenType
        if (token != com.intellij.psi.TokenType.WHITE_SPACE && token != Types.comment) {
            val text = lexer.tokenText
            if (text == "}" || text == "]" || text == ")") depth--
            if (depth < 0) return null
            if (
                depth == 1 &&
                    state == 2 &&
                    token == dev.jetplugins.blood.generated.BloodTypes.STRING
            )
                return Regex(""""([0-9]+\.[0-9]+\.[0-9]+)"""")
                    .matchEntire(text)
                    ?.groupValues
                    ?.get(1)
            state =
                when {
                    depth == 1 && text == "toolchain" -> 1
                    state == 1 && text == ":" -> 2
                    else -> 0
                }
            if (text == "{" || text == "[" || text == "(") depth++
        }
        lexer.advance()
    }
    return null
}

internal fun projectPin(root: File?): String? {
    if (root == null) return null
    for (name in listOf("workspace.blood", "package.blood")) {
        val file = File(root, name)
        if (file.isFile && file.length() < 1048576)
            toolchainPin(file.readText())?.let {
                return it
            }
    }
    return null
}

object Installer {
    fun install(indicator: ProgressIndicator, version: String = release): File =
        installInto(indicator, File(managed.parentFile, version), version) { archive ->
            try {
                HttpRequests.request(
                        "https://github.com/anomalyco/blood/releases/download/v$version/${archive.name}"
                    )
                    .connect { it.saveToFile(archive, indicator) }
            } catch (error: java.io.IOException) {
                indicator.checkCanceled()
                // Redirect errors can include the entire signed release URL.
                throw java.io.IOException(
                    "Could not download Blood $version from GitHub. Check your connection, proxy settings and disk space, then try again.",
                    error,
                )
            }
        }

    internal fun installInto(
        indicator: ProgressIndicator,
        directory: File,
        version: String = release,
        download: (File) -> Unit,
    ): File {
        require(version in bundledChecksums) { "Unsupported Blood release" }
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
        val name = "blood-$version-$os-$arch" + if (SystemInfo.isWindows) ".zip" else ".tar.gz"
        val sha =
            javaClass.getResourceAsStream("/checksums.txt")!!.bufferedReader().useLines { lines ->
                lines.firstOrNull { it.endsWith("  $name") }?.substringBefore(' ')
            } ?: error("No official build for $os $arch")
        val target = managedCompiler(directory)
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
            indicator.text = "Extracting Blood $version"
            val folder = File(tmp, "distribution")
            val extractor =
                if (SystemInfo.isWindows) Decompressor.Zip(archive.toPath())
                else Decompressor.Tar(archive.toPath())
            extractor.extract(folder.toPath())
            val bin = managedCompiler(folder)
            check(bin.isFile && (SystemInfo.isWindows || bin.setExecutable(true))) {
                "Compiler missing in archive"
            }
            indicator.checkCanceled()
            Files.move(folder.toPath(), directory.toPath())
            return directory.resolve(bin.relativeTo(folder))
        } finally {
            tmp.deleteRecursively()
        }
    }
}

class Toolchains(private val project: Project) : BoundConfigurable("Blood") {
    private val s = project.tools()
    private var installed = false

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
                        s.discovery.invalidate()
                        val found = s.discovery.lookup()
                        if (found.isNotEmpty()) path.text = found
                        else
                            Messages.showInfoMessage(
                                project,
                                "Choose the blood executable or install the official toolchain.",
                                "Blood Not Found",
                            )
                    }
                    val pin = projectPin(project.basePath?.let(::File))
                    val version = pin ?: release
                    button("Install Blood $version…") {
                        if (
                            version != release &&
                                !com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(
                                    project
                                )
                        ) {
                            Messages.showErrorDialog(
                                project,
                                "Trust this project before installing its pinned toolchain.",
                                "Blood Toolchain",
                            )
                            return@button
                        }
                        val configured = path.text.trim().ifEmpty { detect() }
                        val root = project.basePath
                        object : Task.Backgroundable(project, "Installing Blood", true) {
                                lateinit var binary: File

                                override fun run(indicator: ProgressIndicator) {
                                    binary =
                                        when {
                                            version in bundledChecksums ->
                                                Installer.install(indicator, version)
                                            configured.isBlank() -> Installer.install(indicator)
                                            else -> File(configured)
                                        }
                                    if (version !in bundledChecksums) {
                                        indicator.text = "Installing project toolchain $version"
                                        val cmd =
                                            GeneralCommandLine(
                                                    binary.absolutePath,
                                                    "toolchain",
                                                    "install",
                                                    version,
                                                )
                                                .withWorkDirectory(root)
                                                .withEnvironment("BLOOD_TOOLCHAIN_AUTO", "0")
                                        val handler =
                                            com.intellij.execution.process.CapturingProcessHandler(
                                                cmd
                                            )
                                        val output =
                                            handler.runProcessWithProgressIndicator(
                                                indicator,
                                                300_000,
                                            )
                                        indicator.checkCanceled()
                                        check(!output.isTimeout && output.exitCode == 0) {
                                            output.stderr
                                                .ifBlank { "Could not install Blood $version" }
                                                .take(1000)
                                        }
                                    }
                                }

                                override fun onSuccess() {
                                    installed = true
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
                    if (nixOS)
                        "On NixOS, choose a working Blood executable or wrapper. Automatic detection checks PATH first."
                    else
                        "Leave the path empty to use the detected installation. Project version pins are respected."
                )
        }
        group("Language server") {
            lateinit var enabled: Cell<javax.swing.JCheckBox>
            row {
                enabled = checkBox("Use the Blood language server").bindSelected(s::server)
                link("Show Log…") { showServerLog(project) }
            }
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
            row { checkBox("Show Blood values in LLDB").bindSelected(s::summaries) }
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
        val before = s.serverConfiguration()
        super.apply()
        // Applying lint, formatter or debugger options should keep the running workspace.
        val refresh = installed && s.server
        installed = false
        if (!refresh && before == s.serverConfiguration()) return
        restartServer(project)
    }
}

class OpenSettings : com.intellij.openapi.project.DumbAwareAction() {
    override fun actionPerformed(e: com.intellij.openapi.actionSystem.AnActionEvent) {
        com.intellij.openapi.options.ShowSettingsUtil.getInstance()
            .showSettingsDialog(e.project, Toolchains::class.java)
    }
}

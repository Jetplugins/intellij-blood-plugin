package dev.jetplugins.blood

import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.util.EnvironmentUtil
import java.io.File
import java.nio.file.Files

internal fun BloodContext.wasm() {
    val targets =
        listOf(
            "WASI executable",
            "Web module",
            "Run WASI with Wasmtime",
            "Inspect with wasm-objdump",
            "Run in embedded browser",
        )
    choose("WebAssembly", targets) { op ->
        val i = targets.indexOf(op)
        if (i >= 2) {
            val file =
                ask("Local module path", "app.wasm")?.let { root.resolve(it).canonicalFile }
                    ?: return@choose
            require(file.isFile && file.extension == "wasm") { "Select a local .wasm file." }
            if (i == 4) {
                browseModule(file)
                return@choose
            }
            val tool = if (i == 2) "wasmtime" else "wasm-objdump"
            val binary =
                findExecutable(
                    if (SystemInfo.isWindows) "$tool.exe" else tool,
                    EnvironmentUtil.getValue("PATH").orEmpty(),
                ) ?: error("Install $tool and add it to PATH.")
            external(binary, listOf(if (i == 2) "run" else "-x", file.path))
        } else {
            val target = if (i == 0) "wasm32-wasip1" else "wasm32-unknown-unknown"
            val out = ask("Output file name", "app.wasm") ?: return@choose
            require(
                out.matches(Regex("""[\w-]+\.wasm""")) &&
                    !Files.exists(
                        root.resolve(out).toPath(),
                        java.nio.file.LinkOption.NOFOLLOW_LINKS,
                    )
            ) {
                "Choose a new .wasm file name."
            }
            val args =
                listOf("build", "--target", target, "-o", out) +
                    if (i == 1) listOf("--emit", "cdylib") else emptyList()
            cli(args) {
                LocalFileSystem.getInstance().refreshIoFiles(listOf(root.resolve(out)))
                details("Built $out", it.ifBlank { target })
            }
        }
    }
}

internal fun BloodContext.external(binary: File, args: List<String>) {
    require(com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project)) {
        "Trust the project first."
    }
    Licensing.problem()?.let { error(it) }
    val owner = project
    val cmd =
        com.intellij.execution.configurations
            .GeneralCommandLine(listOf(binary.path) + args)
            .withWorkDirectory(root)
    object :
            com.intellij.openapi.progress.Task.Backgroundable(
                owner,
                "Running " + binary.name,
                true,
            ) {
            var result = ""

            override fun run(indicator: com.intellij.openapi.progress.ProgressIndicator) {
                val output =
                    com.intellij.execution.process
                        .CapturingProcessHandler(cmd)
                        .runProcessWithProgressIndicator(indicator, 60000)
                result =
                    output.stdout +
                        output.stderr +
                        if (output.isTimeout) "\nTimed out" else "\nExit code " + output.exitCode
            }

            override fun onSuccess() {
                if (!owner.isDisposed) show(binary.name + ".txt", result)
            }
        }
        .queue()
}

internal fun BloodContext.ffi() {
    choose(
        "C Interoperability",
        listOf("Generate C header", "Locate external symbol", "Browse exported functions"),
    ) { action ->
        when (action) {
            "Generate C header" -> {
                val dir = Files.createTempDirectory("blood-headers").toFile()
                val header = dir.resolve("exports.h")
                cli(
                    listOf(
                        "build",
                        "--emit",
                        "cdylib",
                        "--emit-header",
                        header.path,
                        "-o",
                        dir.resolve("exports.bin").path,
                    )
                ) {
                    show("exports.h", header.readText())
                }
            }
            "Locate external symbol" -> {
                val name =
                    ask("C function or type", word)?.takeIf { it.matches(Regex("""\w+""")) }
                        ?: return@choose
                val owner = project
                com.intellij.openapi.application.ReadAction.nonBlocking<List<BloodLocation>> {
                        listOf("h", "c", "hpp")
                            .flatMap { ext ->
                                com.intellij.psi.search.FilenameIndex.getAllFilesByExt(
                                    owner,
                                    ext,
                                    com.intellij.psi.search.GlobalSearchScope.projectScope(owner),
                                )
                            }
                            .asSequence()
                            .filter { it.length < 1000000 }
                            .flatMap { vf ->
                                val re = Regex("""\b$name\b""")
                                com.intellij.openapi.vfs.VfsUtilCore.loadText(vf)
                                    .lineSequence()
                                    .mapIndexedNotNull { i, line ->
                                        re.find(line)?.let {
                                            BloodLocation(
                                                vf.path,
                                                i + 1,
                                                it.range.first + 1,
                                                line.trim().take(100),
                                            )
                                        }
                                    }
                            }
                            .take(300)
                            .toList()
                    }
                    .inSmartMode(owner)
                    .expireWith(owner)
                    .finishOnUiThread(
                        com.intellij.openapi.application.ModalityState.defaultModalityState()
                    ) { rows ->
                        choose("C symbol · $name", rows) { goto(it.path, it.line, it.column) }
                    }
                    .submit(com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService())
            }
            else -> {
                val names =
                    Regex("""@export(?:\([^)]*\))?\s+(?:pub\s+)?fn\s+(\w+)""")
                        .findAll(uiCode(text))
                        .associate { it.groupValues[1] to it.range.first }
                choose("Exported functions", names.keys.toList()) {
                    editor?.caretModel?.moveToOffset(names.getValue(it))
                }
            }
        }
    }
}

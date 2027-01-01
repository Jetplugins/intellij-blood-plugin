package dev.jetplugins.blood

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.progress.ProgressIndicator
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipFile

internal object PreviewBuild {
    private val hashes =
        mapOf(
            "0.0.30" to "1b5791c3b9250ccbdb58b9088da42429eff1aabea235282da04bb669cad0db5a",
            "0.0.29" to "627f3d79509f7f37eab0da1bf6e8ec04515e49d11530c80a9b498f2e44a82055",
            "0.0.28" to "ee5151653b296d44cf1627741a0d6c4e5a50ca15e60ced19858770e3ddf0dbb1",
            "0.0.27" to "5b7a1e318ec20bdd27c6adfbd156d0f51f92f40fa785967058dd5dcd522e2798",
            "0.0.23" to "bc0fe6329c83aab441f5e5fcea87dcbbc5f133c969e964d1c0239fee79c71d97",
            "0.0.26" to "aab80a071cec2a523e6c6b89fc11908adf52f66835b9f92c8c66455f152b1e8d",
        )
    val versions
        get() = hashes.keys.sortedByDescending { it.substringAfterLast('.').toInt() }

    val root
        get() = File(PathManager.getSystemPath(), "blood/ui")

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(65536)
            while (true) {
                val count = input.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        return java.util.HexFormat.of().formatHex(digest.digest())
    }

    fun archive(version: String) =
        File(
            System.getenv("BLOOD_UI_ARCHIVES") ?: root.path,
            version.substringAfterLast('.') + ".zip",
        )

    fun install(version: String, indicator: ProgressIndicator) {
        val dest = File(root, version.substringAfterLast('.') + ".zip")
        root.mkdirs()
        val temp = File.createTempFile("source", ".zip", root)
        try {
            val connection =
                URI("https://codeload.github.com/anomalyco/blood/zip/refs/tags/v$version")
                    .toURL()
                    .openConnection()
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.getInputStream().use { input ->
                temp.outputStream().use { out ->
                    val b = ByteArray(65536)
                    while (true) {
                        indicator.checkCanceled()
                        val n = input.read(b)
                        if (n < 0) break
                        out.write(b, 0, n)
                        require(temp.length() < 150000000) { "Unexpected Blood archive size" }
                    }
                }
            }
            check(hash(temp) == hashes[version]) { "Blood $version source checksum mismatch" }
            Files.move(
                temp.toPath(),
                dest.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            temp.delete()
        }
    }

    fun run(
        dir: File,
        compiler: String,
        args: List<String>,
        linker: String,
        cancel: () -> Unit,
    ): String {
        val log = File(dir, "build.log")
        val builder =
            ProcessBuilder(listOf(compiler) + args)
                .directory(dir)
                .redirectErrorStream(true)
                .redirectOutput(log)
        builder.environment().apply {
            put("BLOOD_TOOLCHAIN_AUTO", "0")
            put("BLOOD_STD_STORE", "0")
            if (linker.isNotBlank()) put("BLOOD_WASM_LD", linker)
        }
        val proc = builder.start()
        try {
            val until = System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(4)
            while (!proc.waitFor(150, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                cancel()
                check(System.nanoTime() < until) {
                    "Blood preview command timed out. Check the compiler and wasm-ld settings."
                }
            }
            val output =
                log.inputStream().use {
                    it.skipNBytes((log.length() - 64000).coerceAtLeast(0))
                    it.readBytes().toString(Charsets.UTF_8).takeLast(16000)
                }
            check(proc.exitValue() == 0) {
                output.ifBlank { "Blood exited with code ${proc.exitValue()}" }
            }
            return output
        } finally {
            if (proc.isAlive) {
                proc.descendants().forEach { it.destroyForcibly() }
                proc.destroyForcibly()
            }
        }
    }

    fun build(
        compiler: String,
        linker: String,
        text: String,
        target: UiTarget,
        initial: String,
        canvas: Boolean,
        siblings: Map<String, String> = emptyMap(),
        cancel: () -> Unit,
    ): Map<String, ByteArray> {
        check(File(compiler).isFile) { "Select a Blood compiler in Settings → Blood." }
        root.mkdirs()
        val dir = Files.createTempDirectory(root.toPath(), "build-").toFile()
        try {
            val versionOutput = run(dir, compiler, listOf("version"), linker, cancel)
            val version =
                Regex("""blood (\d+\.\d+\.\d+)""").find(versionOutput)?.groupValues?.get(1)
            check(version != null && version in hashes) {
                "Supported Blood preview versions are ${versions.joinToString()}. Found $versionOutput"
            }
            val zip = archive(version)
            check(zip.isFile) {
                "Install Blood $version UI sources in Settings → Blood → UI Previews."
            }
            check(hash(zip) == hashes[version]) {
                "Invalid Blood UI archive. Reinstall the $version UI sources."
            }
            val view = previewSource(text)
            val files = mutableMapOf<String, ByteArray>()
            ZipFile(zip).use { z ->
                val prefix = "blood-$version/"
                fun read(name: String) =
                    z.getInputStream(z.getEntry(prefix + name) ?: error("Missing $name")).use {
                        it.readBytes()
                    }
                val template = String(read("tools/ui-preview/frame.blood"), Charsets.UTF_8)
                val frame = target.adapter(template, initial)
                val manifest =
                    String(read("tools/ui-preview/package.blood"), Charsets.UTF_8).let {
                        if (
                            version != "0.0.23" &&
                                version != "0.0.26" &&
                                "name: \"ui.tokens\"" !in it
                        )
                            it.replace(
                                "deps: [",
                                """deps: [
        Dep { name: "ui.tokens", source: .Path { path: "../ui/tokens" } },""",
                            )
                        else it
                    }
                val digest = MessageDigest.getInstance("SHA-256")
                listOf(
                        "v1",
                        hashes.getValue(version),
                        hash(File(compiler)),
                        linker,
                        view,
                        frame,
                        manifest,
                    )
                    .forEach {
                        digest.update(it.toByteArray())
                        digest.update(0)
                    }
                siblings.toSortedMap().forEach { (name, code) ->
                    digest.update(name.toByteArray())
                    digest.update(0)
                    digest.update(code.toByteArray())
                    digest.update(0)
                }
                val key = java.util.HexFormat.of().formatHex(digest.digest())
                val cache = File(root, "modules/$key.wasm")
                if (!cache.isFile) {
                    val libs = mutableListOf("std", "pkg/verify", "pkg/abi", "pkg/ui")
                    if (version != "0.0.23")
                        libs.addAll(listOf("pkg/color", "pkg/gpu", "pkg/motion"))
                    for (entry in z.entries()) {
                        cancel()
                        val path = entry.name.removePrefix(prefix)
                        if (entry.isDirectory || libs.none { path.startsWith("$it/") }) continue
                        val f = File(dir, path)
                        check(f.canonicalFile.toPath().startsWith(dir.canonicalFile.toPath()))
                        f.parentFile.mkdirs()
                        z.getInputStream(entry).use { input ->
                            f.outputStream().use { input.copyTo(it) }
                        }
                    }
                    val members =
                        libs +
                            listOf(
                                "pkg/ui/tokens",
                                "pkg/ui/authority",
                                "pkg/ui/doc",
                                "pkg/ui/handoff",
                                "pkg/ui/render_plan",
                                "pkg/ui/web",
                                "pkg/preview",
                            )
                    File(dir, "workspace.blood")
                        .writeText(
                            "Workspace { members: [" + members.joinToString { "\"$it\"" } + "] }\n"
                        )
                    val pkg = File(dir, "pkg/preview").apply { mkdirs() }
                    File(pkg, "package.blood").writeText(manifest)
                    File(pkg, "view.blood").writeText(view)
                    File(pkg, "frame.blood").writeText(frame)
                    siblings.values.forEachIndexed { i, body ->
                        File(pkg, "helper_$i.blood").writeText(body)
                    }
                    val db = listOf("--db", "db")
                    run(dir, compiler, db + listOf("load", "."), linker, cancel)
                    run(
                        dir,
                        compiler,
                        db +
                            listOf(
                                "build",
                                "preview",
                                "--cdylib",
                                "--target",
                                "wasm32-unknown-unknown",
                                "-o",
                                "surface.wasm",
                            ),
                        linker,
                        cancel,
                    )
                    cancel()
                    cache.parentFile.mkdirs()
                    Files.move(
                        File(dir, "surface.wasm").toPath(),
                        cache.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                    cache.parentFile
                        .listFiles()
                        ?.sortedByDescending { it.lastModified() }
                        ?.drop(16)
                        ?.forEach { if (it != cache) it.delete() }
                }
                files["surface.wasm"] = cache.readBytes()
                files["ui.wgsl"] = read("pkg/ui/linux/shaders.wgsl.inc")
                for (name in listOf("abi", "editor", "host", "render", "trap", "window")) {
                    val js = read("pkg/ui/web/js/$name.js")
                    files["$name.js"] =
                        if (canvas && name == "render")
                            String(js, Charsets.UTF_8)
                                .replace("&& navigator.gpu)", "&& false)")
                                .toByteArray()
                        else js
                }
            }
            return files
        } finally {
            dir.deleteRecursively()
        }
    }
}

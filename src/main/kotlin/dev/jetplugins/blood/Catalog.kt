package dev.jetplugins.blood

import com.google.gson.*
import com.intellij.openapi.ui.*
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import java.io.File

internal fun BloodContext.details(
    titleText: String,
    body: String,
    action: String = "Close",
): Boolean {
    return object : DialogWrapper(project) {
            init {
                title = titleText
                setOKButtonText(action)
                init()
            }

            override fun createActions() =
                if (action == "Close") arrayOf(okAction) else super.createActions()

            override fun createCenterPanel() =
                JBScrollPane(
                        JBTextArea(body).apply {
                            isEditable = false
                            lineWrap = true
                            wrapStyleWord = true
                            caretPosition = 0
                            accessibleContext.accessibleName = titleText
                        }
                    )
                    .apply { preferredSize = JBUI.size(620, 370) }
        }
        .showAndGet()
}

internal fun packageList(data: JsonObject) =
    data.rows("packages").associateBy {
        it.field("name") + "    ·    " + it.field("category") + "    " + it.field("summary")
    }

internal fun BloodContext.packages(suggestion: String? = null) {
    val manifest = root.resolve("package.blood")
    val actions =
        listOf(
            "Browse first-party packages",
            "Add by name or source",
            "Update dependencies",
            "Remove dependency",
            "Why is this installed?",
            "Package information",
            "Fetch locked dependencies",
            "Attach or detach sources",
        )
    fun change(args: List<String>) {
        require(manifest.isFile) { "Select a file inside a Blood package." }
        com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments()
        val workspace =
            generateSequence(root) { it.parentFile }
                .firstOrNull { it.resolve("workspace.blood").isFile } ?: root
        val files =
            listOf(
                manifest,
                workspace.resolve("workspace.blood"),
                workspace.resolve("package.lock"),
            )
        val before = files.map { it.takeIf(File::isFile)?.lastModified() }
        val title = "blood pkg " + args.joinToString(" ")
        if (
            !confirm(
                "Resolve dependencies for ${root.name}? This can contact package hosts.\n\n$title",
                "Preview",
            )
        )
            return
        cli(listOf("--json", "pkg") + args + "--dry-run", online = true) { raw ->
            val plan = JsonParser.parseString(raw).asJsonObject
            require(plan.field("dry_run") == "true" && plan.field("ok") == "true") { raw }
            if (
                details(
                    "Review dependency changes",
                    title + "\n\n" + GsonBuilder().setPrettyPrinting().create().toJson(plan),
                    "Apply",
                )
            ) {
                check(
                    before == files.map { it.takeIf(File::isFile)?.lastModified() } &&
                        files.none { f ->
                            val v = LocalFileSystem.getInstance().findFileByIoFile(f)
                            v != null &&
                                com.intellij.openapi.fileEditor.FileDocumentManager.getInstance()
                                    .isFileModified(v)
                        }
                ) {
                    "Package changed. Preview again."
                }
                cli(listOf("pkg") + args, online = true) { out ->
                    LocalFileSystem.getInstance().refreshIoFiles(files)
                    details("Dependencies", out.ifBlank { "Dependency command completed." })
                }
            }
        }
    }
    fun add(name: String, packageInfo: JsonObject? = null) {
        require(name.isNotBlank() && !name.startsWith("-"))
        choose("Add $name", listOf("Production dependency", "Test dependency")) { kind ->
            val args = mutableListOf("add", name)
            if (kind.startsWith("Test")) args.add("--test")
            val caps = packageInfo?.getAsJsonArray("caps")?.map { it.asString }.orEmpty()
            if (
                caps.isNotEmpty() &&
                    confirm(
                        "Grant $name the following direct capabilities?\n\n" +
                            caps.joinToString() +
                            "\n\nCancel to proceed without grants.",
                        "Grant",
                    )
            ) {
                require(caps.all { it.matches(Regex("[A-Za-z]+")) })
                caps.forEach { args.add("--caps=$it") }
            }
            if (
                packageInfo?.field("ffi") == "own" &&
                    confirm(
                        "Allow native code for $name? Cancel to continue without native access.",
                        "Allow Native Code",
                    )
            )
                args.add("--allow-ffi")
            change(args)
        }
    }
    if (suggestion != null) {
        add(suggestion)
        return
    }
    choose("Blood Packages · " + root.name, actions) { option ->
        when (actions.indexOf(option)) {
            0 ->
                json("pkg", "search") { data ->
                    val all = packageList(data)
                    choose("Available packages · type to search", all.keys.toList()) { label ->
                        val item = all.getValue(label)
                        val name = item.field("name")
                        val summary =
                            item.field("summary") +
                                "\n\nCapabilities    " +
                                item.get("caps") +
                                "\nNative code    " +
                                item.field("ffi") +
                                "\nEarly development    " +
                                item.field("early")
                        if (details(name, summary, "Add Dependency…")) add(name, item)
                    }
                }
            1 -> ask("Package name, path or pinned Git source", word)?.let { add(it) }
            2 -> change(listOf("update"))
            7 -> sources()
            6 ->
                if (confirm("Fetch dependencies from their configured hosts?", "Fetch"))
                    cli(listOf("pkg", "fetch"), online = true)
            else ->
                ask("Dependency name", word)?.let { name ->
                    require(name.matches(Regex("""[\w.]+"""))) { "Invalid dependency" }
                    when (actions.indexOf(option)) {
                        3 -> change(listOf("remove", name))
                        4 -> cli(listOf("pkg", "why", name))
                        else -> cli(listOf("pkg", "info", name))
                    }
                }
        }
    }
}

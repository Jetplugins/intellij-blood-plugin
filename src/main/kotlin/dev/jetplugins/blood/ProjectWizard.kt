package dev.jetplugins.blood

import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.ide.wizard.*
import com.intellij.ide.wizard.NewProjectWizardBaseData.Companion.baseData
import com.intellij.ide.wizard.NewProjectWizardChainStep.Companion.nextStep
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.dsl.builder.*
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

enum class ProjectKind(val label: String, val entry: String) {
    EXECUTABLE("Executable", "main.blood"),
    LIBRARY("Library", "lib.blood"),
    WORKSPACE("Workspace", "workspace.blood"),
    CLI("Command line", "main.blood"),
    VERIFY("Property testing", "checks.blood"),
    UI("Native UI", "main.blood"),
    HTTP("HTTP server", "main.blood");

    override fun toString() = label

    fun files(name: String): Map<String, String> {
        require(valid(name) && name.matches(Regex("[a-z][a-z0-9_]*"))) {
            "Use a lowercase package name without spaces or keywords"
        }
        if (this == WORKSPACE) return mapOf(entry to "Workspace {\n    members: []\n}\n")
        if (this != EXECUTABLE && this != LIBRARY) return starter(this, name)
        val manifest =
            "Package {\n    name: \"" +
                name +
                "\"\n    version: \"0.1.0\"\n" +
                (if (this == EXECUTABLE) "    entry: \"" + name + ".main\"\n" else "") +
                "}\n"
        val greeting = "\"hello from " + name + "\\n\""
        val program =
            "namespace " +
                name +
                "\n\npub fn greet() -> str {\n    " +
                greeting +
                "\n}\n\n" +
                (if (this == EXECUTABLE)
                    "pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {\n    std.sys.Stdio.write_out(greet())?\n}\n\n"
                else "") +
                "test \"greets\" {\n    assert greet() == " +
                greeting +
                "\n}\n"
        return mapOf("package.blood" to manifest, entry to program)
    }

    fun create(root: Path, name: String) {
        val sources = files(name)
        Files.createDirectories(root)
        require(
            sources.keys.none {
                Files.exists(root.resolve(it), java.nio.file.LinkOption.NOFOLLOW_LINKS)
            }
        ) {
            "A project file already exists"
        }
        for ((relative, text) in sources) Files.writeString(
            root.resolve(relative),
            text,
            StandardOpenOption.CREATE_NEW,
        )
    }
}

class BloodProjectWizard : GeneratorNewProjectWizard {
    override val id = "dev.jetplugins.blood.newProject"
    override val name = "Blood"
    override val icon = BloodFileType.icon

    override fun createStep(context: WizardContext): NewProjectWizardStep =
        RootNewProjectWizardStep(context)
            .nextStep(::NewProjectWizardBaseStep)
            .nextStep(::BloodProjectStep)
}

class BloodProjectStep(parent: NewProjectWizardStep) : AbstractNewProjectWizardStep(parent) {
    private var kind = ProjectKind.EXECUTABLE

    override fun setupUI(builder: Panel) {
        val manifest =
            com.intellij.ui.components.JBLabel(
                "package.blood",
                BloodFileType.icon,
                javax.swing.SwingConstants.LEADING,
            )
        val entry =
            com.intellij.ui.components.JBLabel(
                "main.blood",
                BloodFileType.icon,
                javax.swing.SwingConstants.LEADING,
            )
        val details = com.intellij.ui.components.JBLabel("A runnable example and a test")
        with(builder) {
            row("Project type:") {
                comboBox(ProjectKind.entries.toList())
                    .applyToComponent {
                        accessibleContext.accessibleName = "Blood project type"
                        addActionListener {
                            val choice = selectedItem as? ProjectKind ?: return@addActionListener
                            manifest.isVisible = choice != ProjectKind.WORKSPACE
                            entry.text = choice.entry
                            details.text =
                                when (choice) {
                                    ProjectKind.EXECUTABLE -> "A runnable example and a test"
                                    ProjectKind.LIBRARY -> "A public function and a test"
                                    ProjectKind.CLI -> "Print command-line arguments"
                                    ProjectKind.VERIFY ->
                                        "A randomized property test with shrinking"
                                    ProjectKind.UI ->
                                        "Native window and preview · allows UI native calls"
                                    ProjectKind.HTTP ->
                                        "Status endpoint · grants HTTP network and file access"
                                    ProjectKind.WORKSPACE -> "An empty list of member packages"
                                }
                        }
                    }
                    .bindItem(::kind.toNullableProperty())
                    .validationRequestor { validate -> propertyGraph.afterPropagation(validate) }
                    .validationOnApply {
                        val base = requireNotNull(baseData)
                        val name = base.name.trim()
                        val selected = it.selectedItem as ProjectKind
                        if (!valid(name) || !name.matches(Regex("[a-z][a-z0-9_]*")))
                            error(
                                "Start with a lowercase letter and use lowercase letters, digits or underscores."
                            )
                        else if (
                            selected.files(name).keys.any { entry ->
                                Files.exists(Path.of(base.path, name, entry))
                            }
                        )
                            error("Choose a directory without existing Blood files.")
                        else null
                    }
            }
            group("Project files") {
                row { cell(manifest) }
                row { cell(entry) }
                row { cell(details) }
            }
            row { comment("Configure the compiler in Blood settings after creation.") }
        }
    }

    override fun setupProject(project: Project) {
        val data = requireNotNull(baseData)
        val name = data.name.trim()
        val root = Path.of(data.path, name)
        try {
            kind.create(root, name)
        } catch (e: Exception) {
            if (e is com.intellij.openapi.progress.ProcessCanceledException) throw e
            Messages.showErrorDialog(project, e.message.orEmpty(), "Cannot Create Blood Project")
            return
        }
        val path = root.resolve(kind.entry)
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
            if (!project.isDisposed)
                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)?.let {
                    OpenFileDescriptor(project, it).navigate(true)
                }
        }
    }
}

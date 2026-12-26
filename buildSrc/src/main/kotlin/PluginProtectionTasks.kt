import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject

abstract class VerifyPluginProductDescriptorTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val pluginXml: RegularFileProperty

    @TaskAction fun verify() {
        val errors = productDescriptorErrors(pluginXml.get().asFile.readBytes())
        check(errors.isEmpty()) { "Commercial product descriptor verification failed:\n${errors.joinToString("\n")}" }
        logger.lifecycle("Verified commercial product descriptor in ${pluginXml.get().asFile}")
    }
}

abstract class GeneratePluginKeepRulesTask : DefaultTask() {
    @get:Classpath abstract val programJars: ConfigurableFileCollection

    @get:OutputFile abstract val keepRules: RegularFileProperty

    @TaskAction fun generate() {
        val classes = readPluginClasses(programJars.files)
        val resources = pluginResources(programJars.files)
        val descriptorKeep = resources.filterKeys { it.startsWith("META-INF/") && it.endsWith(".xml") }.values.flatMap { descriptorClasses(it, classes.keys) }.toSet()
        check(descriptorKeep.isNotEmpty()) { "No plugin descriptor entry points found" }
        val preserved = descriptorKeep + reflectiveClasses(classes)
        keepRules.get().asFile.apply {
            parentFile.mkdirs()
            writeText("# Generated from packaged descriptors and persistent-state class graphs.\n" + preserved.sorted().joinToString("\n", postfix = "\n") { "-keep class $it { *; }" })
        }
        logger.lifecycle("Generated keep rules for ${descriptorKeep.size} descriptor classes and ${preserved.size - descriptorKeep.size} reflective classes")
    }
}

abstract class ObfuscatePluginJarTask : DefaultTask() {
    @get:Classpath abstract val proguardClasspath: ConfigurableFileCollection

    @get:Classpath abstract val libraryClasspath: ConfigurableFileCollection

    @get:Classpath abstract val programJars: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mainJar: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rules: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val generatedRules: RegularFileProperty

    @get:Input abstract val javaHome: Property<String>

    @get:OutputFile abstract val outputJar: RegularFileProperty

    @get:OutputDirectory abstract val reports: DirectoryProperty

    @get:Inject abstract val execOperations: ExecOperations

    @TaskAction fun obfuscate() {
        val main = mainJar.get().asFile
        val programs = listOf(main) + programJars.files.filter { it != main }.sortedBy(File::getName)
        val output = outputJar.get().asFile
        val report = reports.get().asFile
        output.parentFile.mkdirs()
        report.mkdirs()
        output.delete()
        val jmods = File(javaHome.get(), "jmods").listFiles { file -> file.extension == "jmod" }.orEmpty().sortedBy(File::getName)
        check(jmods.isNotEmpty()) { "A full JDK with jmods is required for ProGuard" }
        val libraries = libraryClasspath.files.filter { it !in programs }
        val arguments = mutableListOf<String>()
        programs.forEach { arguments += listOf("-injars", it.absolutePath + if (it == main) "" else "(!META-INF/MANIFEST.MF)") }
        arguments += listOf("-outjars", output.absolutePath)
        jmods.forEach { arguments += listOf("-libraryjars", it.absolutePath + "(!**.jar;!module-info.class)") }
        libraries.forEach { arguments += listOf("-libraryjars", it.absolutePath + if (it.isFile) "(!META-INF/**,!module-info.class)" else "") }
        arguments += listOf("@${rules.get().asFile.absolutePath}", "@${generatedRules.get().asFile.absolutePath}")
        listOf("mapping", "seeds", "usage", "configuration").forEach { arguments += listOf("-print$it", File(report, "$it.txt").absolutePath) }
        execOperations.javaexec {
            executable = File(javaHome.get(), "bin/java").absolutePath
            mainClass.set("proguard.ProGuard")
            classpath = proguardClasspath
            maxHeapSize = "3g"
            args(arguments)
        }.assertNormalExitValue()
        check(output.isFile) { "ProGuard did not produce $output" }
    }
}

fun verifyProtectedJar(programs: Collection<File>, output: File, mappingFile: File, mustObfuscate: Collection<String> = emptyList()): String {
    val original = readPluginClasses(programs)
    val protected = readPluginClasses(listOf(output))
    val resources = pluginResources(programs)
    val outputResources = pluginResources(listOf(output))
    check(resources.keys == outputResources.keys) { "Resource set changed after obfuscation: missing=${resources.keys - outputResources.keys}, added=${outputResources.keys - resources.keys}" }
    resources.forEach { (name, bytes) ->
        val actual = outputResources[name] ?: error("Resource missing after obfuscation: $name")
        // ProGuard rewrites Kotlin module metadata to match renamed classes.
        if (name.startsWith("META-INF/") && name.endsWith(".kotlin_module")) {
            check(actual.isNotEmpty()) { "Empty Kotlin module metadata: $name" }
        } else {
            check(actual.contentEquals(bytes)) { "Resource changed after obfuscation: $name" }
        }
    }
    val references = resources.filterKeys { it.startsWith("META-INF/") && it.endsWith(".xml") }.values.flatMap { descriptorClasses(it, original.keys) }.toSet()
    val keep = references + reflectiveClasses(original)
    val mapping = classMapping(mappingFile.readText())
    keep.forEach { name -> check(name in protected && mapping[name] == name) { "Reflective entry point was renamed or removed: $name" } }
    keep.forEach { name ->
        check(protected.getValue(name).members.containsAll(original.getValue(name).members)) { "Reflective members were renamed or removed: $name" }
    }
    original.forEach { (name, type) ->
        val mapped = protected[mapping[name]] ?: error("Class is missing from the obfuscated archive: $name")
        check(name !in keep || !type.kotlinMetadata || mapped.kotlinMetadata) { "Kotlin metadata required by platform reflection was removed: $name" }
    }
    val renamed = mapping.filter { (before, after) -> before != after && before in original }
    check(renamed.isNotEmpty()) { "No implementation classes were obfuscated" }
    mustObfuscate.forEach { name ->
        check(name in original && name in renamed) { "Required implementation class was not obfuscated: $name" }
    }
    val coverage = programs.associate { jar ->
        val names = readPluginClasses(listOf(jar)).keys
        val count = names.count { it in renamed }
        check(count > 0) { "No implementation classes were obfuscated in ${jar.name}" }
        jar.name to count
    }
    check(protected.size == original.size) { "Unexpected class count after obfuscation: ${original.size} -> ${protected.size}" }
    return "Preserved ${references.size} descriptor classes, ${keep.size - references.size} reflective classes and ${resources.size} resources. Renamed ${renamed.size}/${original.size} classes.\n" + coverage.entries.joinToString("\n") { "${it.key}: ${it.value} renamed" } + "\n"
}

abstract class VerifyPluginObfuscationTask : DefaultTask() {
    @get:Classpath abstract val programJars: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val protectedJar: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mapping: RegularFileProperty

    @get:OutputFile abstract val report: RegularFileProperty

    @get:Input abstract val mustObfuscateClasses: ListProperty<String>

    init { mustObfuscateClasses.convention(emptyList()) }

    @TaskAction fun verify() {
        val summary = verifyProtectedJar(programJars.files, protectedJar.get().asFile, mapping.get().asFile, mustObfuscateClasses.get())
        report.get().asFile.apply {
            parentFile.mkdirs()
            writeText(summary)
        }
        logger.lifecycle(summary)
    }
}

/** Inspect the ZIP that will be signed/published, not just an intermediate sandbox. */
fun verifyProtectedDistribution(archive: File, protectedJar: File, runtimeJars: Collection<File> = emptyList()) {
    ZipFile(archive).use { zip ->
        val entries = zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".jar") }.toList()
        val main = entries.singleOrNull { it.name.substringAfterLast('/') == protectedJar.name }
            ?: error("Distribution must contain exactly one protected plugin JAR")
        check(zip.getInputStream(main).readBytes().contentEquals(protectedJar.readBytes())) { "Distribution contains a different plugin JAR than the verified obfuscated output" }
        runtimeJars.forEach { dependency ->
            val entry = entries.singleOrNull { it.name.substringAfterLast('/') == dependency.name }
                ?: error("Runtime dependency missing or duplicated in distribution: ${dependency.name}")
            check(zip.getInputStream(entry).readBytes().contentEquals(dependency.readBytes())) { "Runtime dependency changed in distribution: ${dependency.name}" }
        }
        entries.filter { it != main }.forEach { entry ->
            java.util.zip.ZipInputStream(zip.getInputStream(entry)).use { inner ->
                var nested = inner.nextEntry
                while (nested != null) {
                    check(!nested.name.startsWith("dev/jetplugins/blood/") || !nested.name.endsWith(".class")) { "Unprotected Blood class shipped in ${entry.name}: ${nested.name}" }
                    nested = inner.nextEntry
                }
            }
        }
    }
}

abstract class VerifyPluginDistributionTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val pluginArchive: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val protectedJar: RegularFileProperty
    @get:Classpath abstract val runtimeJars: ConfigurableFileCollection
    @get:OutputFile abstract val report: RegularFileProperty

    @TaskAction fun verify() {
        verifyProtectedDistribution(pluginArchive.get().asFile, protectedJar.get().asFile, runtimeJars.files)
        ZipFile(protectedJar.get().asFile).use { jar ->
            val required = mapOf(
                "THIRD_PARTY_NOTICES.md" to "Third-party notices",
                "idea-blood/LICENSE" to "Mike Hartington",
                "ij-blood/LICENSE.md" to "Apache License",
                "ij-blood/NOTICE.md" to "Eugene Petrenko",
                "bloodlines/LICENSE" to "Apache License",
                "bloodlines/NOTICE" to "Stanislav Yurin",
            )
            for ((path, marker) in required) {
                val notice = requireNotNull(jar.getEntry("META-INF/licenses/$path")) { "Missing attribution $path" }
                check(jar.getInputStream(notice).bufferedReader().use { it.readText() }.contains(marker)) { "Invalid attribution $path" }
            }
        }
        val xml = pluginResources(listOf(protectedJar.get().asFile)).getValue("META-INF/plugin.xml")
        check(productDescriptorErrors(xml).isEmpty()) { "Commercial descriptor missing from protected distribution" }
        report.get().asFile.apply {
            parentFile.mkdirs()
            writeText("Verified commercial product metadata, third-party notices, exact protected JAR bytes and ${runtimeJars.files.size} unchanged runtime libraries. No unprotected first-party classes shipped.\n")
        }
        logger.lifecycle(report.get().asFile.readText())
    }
}

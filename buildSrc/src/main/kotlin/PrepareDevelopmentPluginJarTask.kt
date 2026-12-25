import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** A separate local-run artifact; commercial packaging always uses the original JAR. */
abstract class PrepareDevelopmentPluginJarTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mainJar: RegularFileProperty

    @get:OutputFile abstract val outputJar: RegularFileProperty

    @TaskAction fun prepare() {
        val bytes = developmentPluginJar(mainJar.get().asFile.readBytes())
        outputJar.get().asFile.apply {
            parentFile.mkdirs()
            writeBytes(bytes)
        }
    }
}

fun developmentPluginJar(bytes: ByteArray): ByteArray {
    var descriptors = 0
    val result = rewriteArchive(bytes) { name, content ->
        if (name != "META-INF/plugin.xml") {
            content
        } else {
            check(productDescriptorErrors(content).isEmpty()) { "Development input must contain valid commercial metadata" }
            val xml = content.toString(Charsets.UTF_8)
            val pattern = Regex("<product-descriptor\\b[^>]*(?:/>|>\\s*</product-descriptor>)")
            check(pattern.findAll(xml).count() == 1) { "Expected one commercial descriptor in development input" }
            descriptors++
            xml.replace(pattern, "").toByteArray(Charsets.UTF_8)
        }
    }
    check(descriptors == 1) { "Development input must contain META-INF/plugin.xml" }
    return result
}

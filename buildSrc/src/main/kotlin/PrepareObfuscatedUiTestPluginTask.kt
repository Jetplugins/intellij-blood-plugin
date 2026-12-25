import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** UI Driver tests use the release bytecode with only the paid-product gate removed.
 * This local fixture is never a buildPlugin/signPlugin/publishPlugin input.
 */
abstract class PrepareObfuscatedUiTestPluginTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val pluginArchive: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val protectedJar: RegularFileProperty

    @get:OutputFile abstract val outputArchive: RegularFileProperty

    @TaskAction fun prepare() {
        val source = pluginArchive.get().asFile
        val protected = protectedJar.get().asFile
        verifyProtectedDistribution(source, protected)
        var changed = 0
        val testJar = rewriteArchive(protected.readBytes()) { name, bytes ->
            if (name != "META-INF/plugin.xml") {
                bytes
            } else {
                check(productDescriptorErrors(bytes).isEmpty()) { "Production archive must contain valid commercial metadata" }
                val xml = bytes.toString(Charsets.UTF_8)
                val pattern = Regex("<product-descriptor\\b[^>]*(?:/>|>\\s*</product-descriptor>)")
                check(pattern.findAll(xml).count() == 1) { "Expected one commercial descriptor in production archive" }
                changed++
                xml.replace(pattern, "").toByteArray()
            }
        }
        check(changed == 1)
        val result = rewriteArchive(source.readBytes()) { name, bytes ->
            if (name.substringAfterLast('/') == protected.name) testJar else bytes
        }
        outputArchive.get().asFile.apply {
            parentFile.mkdirs()
            writeBytes(result)
        }
        logger.lifecycle("Prepared local UI fixture from obfuscated release bytes; only the product descriptor was removed. Production ZIP is unchanged.")
    }
}

fun rewriteArchive(bytes: ByteArray, transform: (String, ByteArray) -> ByteArray): ByteArray {
    val buffer = ByteArrayOutputStream()
    ZipInputStream(ByteArrayInputStream(bytes)).use { input ->
        ZipOutputStream(buffer).use { output ->
            var entry = input.nextEntry
            while (entry != null) {
                val current = entry
                output.putNextEntry(ZipEntry(current.name).apply { time = current.time })
                if (!current.isDirectory) output.write(transform(current.name, input.readBytes()))
                output.closeEntry()
                entry = input.nextEntry
            }
        }
    }
    return buffer.toByteArray()
}

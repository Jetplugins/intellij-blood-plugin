import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element
import java.net.URI
import java.net.URLEncoder
import java.time.Instant

/** Check the public installation index, not Gradle/Verifier's locally cached ZIPs. */
abstract class VerifyMarketplaceDependencyTask : DefaultTask() {
    @get:Input abstract val pluginId: Property<String>
    @get:Input abstract val minimumVersion: Property<String>
    @get:Input abstract val ideBuilds: ListProperty<String>
    @get:OutputFile abstract val report: RegularFileProperty

    init { outputs.upToDateWhen { false } }

    @TaskAction fun verify() {
        val lines = mutableListOf("Checked public Marketplace dependency availability at ${Instant.now()}")
        for (build in ideBuilds.get()) {
            fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)
            val url = URI("https://plugins.jetbrains.com/plugins/list?pluginId=${encode(pluginId.get())}&build=${encode(build)}").toURL()
            fun fetch() = url.openConnection().apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "Blood-Pro-Dependency-Validation")
            }.getInputStream().use { it.readNBytes(2_000_001) }
            val bytes = try {
                fetch()
            } catch (_: java.net.SocketTimeoutException) {
                logger.warn("Marketplace dependency lookup timed out, retrying once")
                fetch()
            }
            check(bytes.size <= 2_000_000) { "Marketplace returned an unexpectedly large dependency index" }
            val version = marketplaceDependencyVersion(bytes, pluginId.get(), minimumVersion.get())
            lines += "$build: ${pluginId.get()} $version publicly resolvable (minimum ${minimumVersion.get()})"
        }
        report.get().asFile.apply { parentFile.mkdirs(); writeText(lines.joinToString("\n", postfix = "\n")) }
        logger.lifecycle(lines.joinToString("\n"))
    }
}

fun marketplaceDependencyVersion(xml: ByteArray, id: String, minimum: String): String {
    fun versionParts(value: String): List<Int> {
        check(Regex("[0-9]+(?:\\.[0-9]+)*").matches(value)) { "Expected a stable numeric plugin version, found $value" }
        return value.split('.').map(String::toInt)
    }
    fun child(element: Element, tag: String): String? = (0 until element.childNodes.length)
        .mapNotNull { element.childNodes.item(it) as? Element }.firstOrNull { it.tagName == tag }?.textContent?.trim()
    val nodes = parsePluginXml(xml).getElementsByTagName("idea-plugin")
    val plugin = (0 until nodes.length).map { nodes.item(it) as Element }.singleOrNull { child(it, "id") == id }
        ?: error("Mandatory dependency $id has no unique compatible public Marketplace update")
    val version = child(plugin, "version") ?: error("Marketplace update for $id has no version")
    val actual = versionParts(version)
    val required = versionParts(minimum)
    val comparison = (0 until maxOf(actual.size, required.size)).map { (actual.getOrNull(it) ?: 0).compareTo(required.getOrNull(it) ?: 0) }.firstOrNull { it != 0 } ?: 0
    check(comparison >= 0) { "Marketplace offers $id $version, but Blood Pro requires at least $minimum" }
    return version
}

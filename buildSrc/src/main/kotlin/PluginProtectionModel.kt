import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

private const val PREFIX = "dev.jetplugins.blood."

data class ProtectedClass(val name: String, val parent: String?, val interfaces: List<String>, val fields: Set<String>, val state: String?, val service: Boolean, val members: Set<String> = emptySet(), val kotlinMetadata: Boolean = false)

fun readPluginClasses(jars: Collection<File>): Map<String, ProtectedClass> = buildMap {
    jars.forEach { jar ->
        ZipFile(jar).use { zip ->
            zip.entries().asSequence().filter { it.name.endsWith(".class") && !it.name.endsWith("module-info.class") }.forEach { entry ->
                var name = ""
                var parent: String? = null
                var interfaces = emptyList<String>()
                val fields = linkedSetOf<String>()
                val members = linkedSetOf<String>()
                var state: String? = null
                var service = false
                var kotlinMetadata = false
                ClassReader(zip.getInputStream(entry).readBytes()).accept(
                    object : ClassVisitor(Opcodes.ASM9) {
                        override fun visit(version: Int, access: Int, className: String, signature: String?, superName: String?, implemented: Array<out String>?) {
                            name = className.replace('/', '.')
                            parent = superName?.replace('/', '.')
                            interfaces = implemented.orEmpty().map { it.replace('/', '.') }
                        }
                        override fun visitAnnotation(descriptor: String, visible: Boolean): org.objectweb.asm.AnnotationVisitor? {
                            if (descriptor == "Lkotlin/Metadata;") kotlinMetadata = true
                            if (descriptor == "Lcom/intellij/openapi/components/Service;") service = true
                            return null
                        }
                        override fun visitField(access: Int, fieldName: String, descriptor: String, signature: String?, value: Any?): FieldVisitor? {
                            members += "F:$fieldName"
                            val type = Type.getType(descriptor)
                            val element = if (type.sort == Type.ARRAY) type.elementType else type
                            if (element.sort == Type.OBJECT) fields += element.className
                            signature?.let { Regex("L(dev/jetplugins/blood/[^;<]+)").findAll(it).forEach { match -> fields += match.groupValues[1].replace('/', '.') } }
                            return null
                        }
                        override fun visitMethod(access: Int, methodName: String, descriptor: String, signature: String?, exceptions: Array<out String>?): MethodVisitor? {
                            members += "M:$methodName:${Type.getArgumentTypes(descriptor).size}"
                            if (methodName == "getState" && Type.getArgumentTypes(descriptor).isEmpty()) {
                                val result = Type.getReturnType(descriptor)
                                if (result.sort == Type.OBJECT && result.className.startsWith(PREFIX)) state = result.className
                            }
                            return null
                        }
                    },
                    ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES,
                )
                require(name !in this) { "Duplicate program class $name in $jar" }
                put(name, ProtectedClass(name, parent, interfaces, fields, state, service, members, kotlinMetadata))
            }
        }
    }
}

fun parsePluginXml(bytes: ByteArray): Element = DocumentBuilderFactory.newInstance().apply {
    isNamespaceAware = false
    setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    setFeature("http://xml.org/sax/features/external-general-entities", false)
    setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    isXIncludeAware = false
    isExpandEntityReferences = false
}.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement

fun descriptorClasses(xml: ByteArray, classes: Set<String>): Set<String> {
    val result = linkedSetOf<String>()
    val classAttributes = setOf("class", "className", "factoryClass", "implementation", "implementationClass", "instance", "serviceImplementation", "serviceInterface", "interface", "beanClass", "provider")
    val reference = Regex("dev\\.jetplugins\\.blood\\.[A-Za-z_$][A-Za-z0-9_.$]*")
    fun record(value: String, required: Boolean) {
        reference.findAll(value).forEach { match ->
            val candidate = match.value
            when {
                candidate in classes -> result += candidate
                candidate.substringBeforeLast('.') in classes -> result += candidate.substringBeforeLast('.') // Icon field
                required -> error("Descriptor references a missing plugin class: $candidate")
            }
        }
    }
    fun visit(element: Element) {
        for (i in 0 until element.attributes.length) {
            val attribute = element.attributes.item(i)
            record(attribute.nodeValue, attribute.nodeName in classAttributes)
        }
        if (element.tagName in setOf("className", "implementationClass", "serviceImplementation")) record(element.textContent.trim(), true)
        for (i in 0 until element.childNodes.length) (element.childNodes.item(i) as? Element)?.let(::visit)
    }
    visit(parsePluginXml(xml))
    return result
}

fun reflectiveClasses(classes: Map<String, ProtectedClass>): Set<String> {
    fun inherits(name: String, target: String, seen: MutableSet<String> = mutableSetOf()): Boolean {
        if (name == target) return true
        if (!seen.add(name)) return false
        val type = classes[name] ?: return false
        return (type.interfaces + listOfNotNull(type.parent)).any { inherits(it, target, seen) }
    }
    val stableModels = setOf("${PREFIX}BloodRun")
    val keep = classes.values.filter { it.name in stableModels || it.name.startsWith("${PREFIX}generated.") || it.service || inherits(it.name, "com.intellij.platform.workspace.storage.EntitySource") || inherits(it.name, "com.intellij.platform.workspace.storage.WorkspaceEntity") || inherits(it.name, "com.intellij.openapi.components.PersistentStateComponent") || inherits(it.name, "com.intellij.execution.configurations.RunConfigurationOptions") || inherits(it.name, "com.intellij.xdebugger.breakpoints.XBreakpointProperties") }.mapTo(linkedSetOf()) { it.name }
    val pending = ArrayDeque<String>()
    keep.forEach { name ->
        classes[name]?.state?.let(pending::add)
        if (inherits(name, "com.intellij.execution.configurations.RunConfigurationOptions")) pending.add(name)
    }
    val visited = mutableSetOf<String>()
    while (pending.isNotEmpty()) {
        val name = pending.removeFirst()
        if (!visited.add(name)) continue
        val type = classes[name] ?: continue
        keep += name
        type.fields.filter { it.startsWith(PREFIX) }.forEach(pending::add)
        type.parent?.takeIf { it.startsWith(PREFIX) }?.let(pending::add)
    }
    return keep
}

fun productDescriptorErrors(xml: ByteArray): List<String> {
    val root = parsePluginXml(xml)
    val descriptors = (0 until root.childNodes.length).mapNotNull { root.childNodes.item(it) as? Element }.filter { it.tagName == "product-descriptor" }
    if (descriptors.size != 1) return listOf("Expected exactly one active, direct product-descriptor; found ${descriptors.size}")
    val descriptor = descriptors.single()
    return buildList {
        val code = descriptor.getAttribute("code")
        if (!Regex("P[A-Z]{3,14}").matches(code)) add("Product code must contain 4–15 uppercase letters and start with P")
        val date = descriptor.getAttribute("release-date")
        if (!Regex("[0-9]{8}").matches(date) || runCatching { LocalDate.parse(date, DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT)) }.isFailure) add("release-date must be a real date in YYYYMMDD format")
        val version = descriptor.getAttribute("release-version")
        val releaseNumber = version.toIntOrNull()
        if (!Regex("[0-9]{2,}").matches(version) || releaseNumber == null || releaseNumber < 10) {
            add("release-version must be an integer of at least 10")
        } else {
            // Match JetBrains' ProductReleaseVersionVerifier: the final digit is
            // the minor version; preceding digits are the major version.
            val pluginVersion = (0 until root.childNodes.length)
                .mapNotNull { root.childNodes.item(it) as? Element }
                .firstOrNull { it.tagName == "version" }?.textContent.orEmpty()
            val parts = pluginVersion.split('.')
            val major = parts.firstOrNull()?.toIntOrNull()
            val minor = parts.getOrNull(1)?.substringBefore('-')?.toIntOrNull() ?: 0
            if (major != null && (major != releaseNumber / 10 || minor != releaseNumber % 10)) {
                add("release-version $version must match the plugin's major.minor version $pluginVersion")
            }
        }
        if (descriptor.getAttribute("optional") == "true" || descriptor.getAttribute("eap") == "true") add("The commercial distribution must not declare optional=true or eap=true")
    }
}

fun pluginResources(jars: Collection<File>): Map<String, ByteArray> = buildMap {
    jars.forEach { jar ->
        ZipFile(jar).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory && !it.name.endsWith(".class") }.forEach { entry ->
                val bytes = zip.getInputStream(entry).readBytes()
                val previous = get(entry.name)
                require(previous == null || previous.contentEquals(bytes)) { "Conflicting resource ${entry.name} in $jar" }
                put(entry.name, bytes)
            }
        }
    }
}

fun classMapping(text: String): Map<String, String> = text.lineSequence().filter { it.isNotBlank() && !it.startsWith(' ') && !it.startsWith('#') && it.endsWith(':') }.associate { line ->
    val (source, target) = line.removeSuffix(":").split(" -> ")
    source to target
}

package dev.jetplugins.blood

import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.sun.management.OperatingSystemMXBean
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import jdk.jfr.Recording

/**
 * Opt-in measurements. Run with BLOOD_PROFILE=1 and Gradle test --rerun --tests
 * '*EditorProfileTest'.
 */
class EditorProfileTest : BasePlatformTestCase() {
    private var serverEnabled = false

    override fun setUp() {
        super.setUp()
        serverEnabled = project.tools().server
        project.tools().server = false
    }

    override fun tearDown() {
        try {
            project.tools().server = serverEnabled
        } finally {
            super.tearDown()
        }
    }

    private val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
    private val os = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean

    private fun measure(label: String, action: () -> Unit) {
        val allocated = threads.totalThreadAllocatedBytes
        val cpu = os.processCpuTime
        val start = System.nanoTime()
        action()
        val elapsed = System.nanoTime() - start
        val cpuTime = os.processCpuTime - cpu
        val bytes = threads.totalThreadAllocatedBytes - allocated
        println("PROFILE,$label,${elapsed / 1000},${cpuTime / 1000},$bytes")
    }

    private fun profile(label: String, action: () -> Unit) {
        if (System.getenv("BLOOD_PROFILE") != "jfr") return action()
        val folder = Files.createDirectories(Path.of("build/reports/blood-profile"))
        Recording().use { recording ->
            recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(2))
            recording.enable("jdk.ObjectAllocationSample").withStackTrace()
            recording.start()
            action()
            recording.stop()
            recording.dump(folder.resolve("$label.jfr"))
        }
    }

    fun testNamespaceCompletion() {
        if (System.getenv("BLOOD_PROFILE") == null) return
        val trees = mutableListOf<dev.jetplugins.blood.engine.psi.BloodFile>()
        for (count in listOf(1, 10, 120)) {
            for (i in trees.size until count) {
                val text = buildString {
                    append("namespace catalog\n")
                    repeat(40) { j ->
                        val name = if (i == 0 && j < 2) "rareMatch$j" else "compute_${i}_$j"
                        append("pub fn $name(value: u64) -> u64 { value + $j }\n")
                    }
                }
                trees +=
                    requireNotNull(myFixture.addFileToProject("lib$i.blood", text).expressions())
            }
            myFixture.configureByText(
                "caller$count.blood",
                "namespace client\nfn run() { catalog.rareMa<caret> }",
            )
            // Finish indexing outside the timed section.
            assertEquals(count, NamespaceIndex.entries(project, "catalog").count())
            println("TREES,$count,before,${trees.count { it.isContentsLoaded }}")
            profile("completion-$count") {
                repeat(8) { pass ->
                    measure("completion-$count,$pass") { myFixture.completeBasic() }
                    val names = myFixture.lookupElementStrings.orEmpty()
                    assertTrue(
                        names.toString(),
                        names.containsAll(listOf("rareMatch0", "rareMatch1")),
                    )
                    LookupManager.getInstance(project).hideActiveLookup()
                    if (pass == 0)
                        println("TREES,$count,first,${trees.count { it.isContentsLoaded }}")
                }
            }
        }
        myFixture.configureByText("all.blood", "namespace client\nfn run() { catalog.<caret> }")
        println("TREES,all,before,${trees.count { it.isContentsLoaded }}")
        profile("completion-all") {
            repeat(4) { pass ->
                measure("completion-all,$pass") { myFixture.completeBasic() }
                val names = myFixture.lookupElementStrings.orEmpty()
                assertTrue(
                    "Only ${names.size} results",
                    names.size >= 40 && names.any { it.startsWith("compute_") },
                )
                LookupManager.getInstance(project).hideActiveLookup()
                if (pass == 0) println("TREES,all,first,${trees.count { it.isContentsLoaded }}")
            }
        }
        profile("completion-popup") {
            repeat(4) { pass ->
                measure("completion-popup,$pass") { myFixture.complete(CompletionType.BASIC, 0) }
                val names = myFixture.lookupElementStrings.orEmpty()
                println("POPUP,$pass,${names.size}")
                assertTrue(names.any { it.startsWith("compute_") })
                LookupManager.getInstance(project).hideActiveLookup()
            }
        }
        myFixture.configureByText(
            "last.blood",
            "namespace client\nfn run() { catalog.compute_99_3<caret> }",
        )
        myFixture.complete(CompletionType.BASIC, 0)
        assertTrue("compute_99_39" in myFixture.lookupElementStrings.orEmpty())
    }

    fun testUsageCounts() {
        if (System.getenv("BLOOD_PROFILE") == null) return
        val source = buildString {
            append("namespace stats\n")
            repeat(40) { append("fn metric$it() {}\nfn idle$it() {}\n") }
            append("fn sharedMetric() {}\nfn commonMetric() {}\n")
        }
        val file = myFixture.addFileToProject("stats.blood", source)
        repeat(120) { i ->
            val calls = buildString {
                if (i < 40) append("metric$i()\n")
                if (i < 8) append("sharedMetric()\n")
                append("commonMetric()")
            }
            myFixture.addFileToProject("client$i.blood", "namespace stats\nfn run$i() { $calls }")
        }
        val provider = UsageCounts()
        val targets = file.names().filter(provider::acceptsElement)
        assertEquals(82, targets.size)
        assertEquals(1, DeclarationIndex.named(project, "commonMetric").size)
        val search = PsiSearchHelper.getInstance(project)
        val scope = GlobalSearchScope.projectScope(project)
        fun hints(prefix: String, size: Int, expected: String?) {
            val group = targets.filter { it.name.startsWith(prefix) }
            assertEquals(size, group.size)
            val cost = search.isCheapEnoughToSearch(group.first().name, scope, null)
            println("SEARCH,$prefix,$cost")
            profile("hints-$prefix") {
                repeat(8) { pass ->
                    measure("hints-$prefix,$pass") {
                        for (target in group) assertEquals(expected, provider.getHint(target, file))
                    }
                }
            }
        }
        hints("idle", 40, null)
        hints("metric", 40, "1 usage")
        hints("sharedMetric", 1, "8 usages")
        val tooMany =
            search.isCheapEnoughToSearch("commonMetric", scope, null) ==
                PsiSearchHelper.SearchCostResult.TOO_MANY_OCCURRENCES
        hints("commonMetric", 1, if (tooMany) null else "100+ usages")
    }
}

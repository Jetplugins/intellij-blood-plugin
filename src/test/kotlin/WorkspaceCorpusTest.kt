package dev.jetplugins.blood

import com.intellij.psi.*
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.jetplugins.blood.engine.psi.BloodReferenceExprImpl
import dev.jetplugins.blood.engine.semantics.BloodSemantics
import java.io.File

class WorkspaceCorpusTest : BasePlatformTestCase() {
    fun testExpressionTree() {
        val file =
            myFixture.configureByText(
                "models.blood",
                "namespace store\nstruct Box<T> { value: T }\nfn get(b: Box<u64>) -> u64 { b.value + 2 * 3 }",
            )
        val ast = requireNotNull(file.expressions())
        assertSame(file.viewProvider, ast.viewProvider)
        assertNull(PsiTreeUtil.findChildOfType(ast, PsiErrorElement::class.java))
        val value =
            PsiTreeUtil.findChildrenOfType(ast, BloodReferenceExprImpl::class.java).last {
                it.text == "value"
            }
        assertEquals("u64", BloodSemantics.inferTypeAt(value)?.displayName())
        assertNotNull(value.reference.resolve())
    }

    fun testWorkspaceSources() {
        val dirs = System.getenv("BLOOD_CORPUS") ?: return
        val report = File("build/reports/blood-corpus")
        report.mkdirs()
        val failures = mutableListOf<String>()
        for (dir in dirs.split(File.pathSeparator).map(::File)) {
            val files =
                dir.walkTopDown()
                    .onEnter { !it.name.startsWith(".") }
                    .filter { it.isFile && it.extension == "blood" }
                    .toList()
            assertTrue(dir.toString(), files.isNotEmpty())
            val pinnedCount =
                when (dir.name) {
                    "blood-corpus",
                    "blood-0.0.23" -> 6135
                    "blood-0.0.27" -> 6774
                    "blood-0.0.28" -> 6800
                    "blood-0.0.29" -> 7018
                    "blood-0.0.30" -> 7022
                    "bloodshot-corpus" -> 890
                    "thorn" -> 37
                    "bpack" -> 43
                    else -> null
                }
            if (pinnedCount != null) assertEquals(dir.name, pinnedCount, files.size)
            val problems = mutableListOf<String>()
            var refs = 0
            var characters = 0
            for (source in files) {
                val contents = source.readText().replace("\r\n", "\n")
                val file =
                    PsiFileFactory.getInstance(project)
                        .createFileFromText(source.name, BloodFileType, contents)
                val semantic = requireNotNull(file.expressions())
                for (tree in listOf(file, semantic)) {
                    assertEquals(source.path, contents, tree.text)
                    val errors = PsiTreeUtil.findChildrenOfType(tree, PsiErrorElement::class.java)
                    for (e in errors) {
                        val i = e.textOffset
                        problems +=
                            "${source.relativeTo(dir)}:${contents.take(i).count { it=='\n' }+1} ${tree.language.id} ${e.errorDescription} " +
                                contents
                                    .substring(maxOf(0, i - 25), minOf(contents.length, i + 26))
                                    .replace('\n', ' ')
                    }
                }
                refs += file.names().size
                characters += contents.length
            }
            val summary =
                "${dir.name} files=${files.size} chars=$characters names=$refs diagnostics=${problems.size}"
            println(summary)
            File(report, dir.name + ".txt")
                .writeText((listOf(summary) + problems).joinToString("\n"))
            if (problems.isNotEmpty()) failures += summary
        }
        assertTrue(failures.joinToString(), failures.isEmpty())
    }
}

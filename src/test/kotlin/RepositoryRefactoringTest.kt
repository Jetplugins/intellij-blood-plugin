package dev.jetplugins.blood

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * Test real, pinned checkouts using a disposable IntelliJ project. Never write to the source
 * checkout.
 */
class RepositoryRefactoringTest : BasePlatformTestCase() {
    fun testCsv() =
        rename(
            "blood-0.0.23",
            "pkg/csv",
            "grammar.blood",
            "count_newlines",
            "count_line_breaks",
            "csv_tests.blood",
        )

    fun testOci() =
        rename(
            "bpack",
            "lib/oci",
            "image.blood",
            "archive_header",
            "create_archive_header",
            "oci_tests.blood",
        )

    fun testFarm() =
        rename(
            "bloodshot-corpus",
            "tools/farm",
            "spec.blood",
            "parse_frames",
            "parse_frame_list",
            "farm_unit_tests.blood",
        )

    fun testThorn() =
        rename("thorn", "src", "git.blood", "commit_id", "is_commit_id", "catalog.blood")

    private fun rename(
        repo: String,
        subdir: String,
        source: String,
        before: String,
        after: String,
        caller: String,
    ) {
        val roots = System.getenv("BLOOD_CORPUS")?.split(File.pathSeparator)?.map(::File) ?: return
        val root = roots.singleOrNull { it.name == repo } ?: return
        val inputs = File(root, subdir).listFiles()!!.filter { it.extension == "blood" }
        val files = inputs.associate {
            it.name to myFixture.addFileToProject(it.name, it.readText().replace("\r\n", "\n"))
        }
        myFixture.enableInspections(
            DeclarationInspection(),
            ManifestInspection(),
            SimplifyInspection(),
            UnusedBindingInspection(),
        )
        fun checkEditor() {
            val findings =
                myFixture.doHighlighting(
                    com.intellij.lang.annotation.HighlightSeverity.WEAK_WARNING
                )
            assertTrue(
                "$repo ${myFixture.file.name}: " +
                    findings.take(12).joinToString {
                        it.description.orEmpty() + " at " + it.startOffset
                    },
                findings.isEmpty(),
            )
        }
        val file = files.getValue(source)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        checkEditor()
        val declaration = file.names().single { it.kind == "fn" && it.name == before }
        val usage = files.getValue(caller).names().first { it.name == before }
        assertEquals(declaration, usage.reference?.resolve())
        myFixture.editor.caretModel.moveToOffset(declaration.textOffset + 1)
        myFixture.renameElementAtCaret(after)
        checkEditor()
        assertTrue(file.text.contains("fn $after("))
        assertTrue(files.getValue(caller).text.contains("$after("))
        val out = File("build/reports/blood-corpus/refactored", File(subdir).name)
        out.mkdirs()
        var changed = 0
        for (input in inputs) {
            val updated = files.getValue(input.name)
            if (updated.text != input.readText().replace("\r\n", "\n")) {
                changed++
                if (input.name != source) {
                    myFixture.configureFromExistingVirtualFile(updated.virtualFile)
                    checkEditor()
                    val callers = updated.names().filter { it.name == after }
                    assertTrue(callers.isNotEmpty())
                    for (call in callers) {
                        assertEquals(input.path, file, call.reference?.resolve()?.containingFile)
                    }
                }
            }
            assertFalse(input.path, Regex("""\b$before\(""").containsMatchIn(updated.text))
            for (tree in updated.viewProvider.allFiles) assertNull(
                input.path,
                PsiTreeUtil.findChildOfType(tree, PsiErrorElement::class.java),
            )
            File(out, input.name).writeText(updated.text)
        }
        assertTrue(changed >= 2)
        println("$repo renamed $before in $changed files")
    }
}

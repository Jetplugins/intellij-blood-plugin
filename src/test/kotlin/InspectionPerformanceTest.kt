package dev.jetplugins.blood

import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlin.system.measureNanoTime

class InspectionPerformanceTest : BasePlatformTestCase() {
    fun testRepeatedLocalNamesInSeparateFunctions() {
        var sample = 0
        fun inspect(count: Int) {
            val source = buildString {
                repeat(count) { i ->
                    append(
                        "fn read$i(item: u64) {\n    let value = item\n    let spare$i = 42\n}\n"
                    )
                }
            }
            val file = myFixture.addFileToProject("sample${sample++}.blood", source)
            val names = file.names()
            fun run(tool: LocalInspectionTool, expected: Int): Long {
                val holder = ProblemsHolder(InspectionManager.getInstance(project), file, false)
                val visitor = tool.buildVisitor(holder, false)
                val elapsed = measureNanoTime { names.forEach { it.accept(visitor) } }
                assertEquals(expected, holder.resultCount)
                return elapsed / 1000
            }
            val declarations = run(DeclarationInspection(), 0)
            val unused = run(UnusedBindingInspection(), count)
            val uses = names.filter { it.name == "item" && it.kind == null }
            assertEquals(count, uses.size)
            val lookup =
                measureNanoTime {
                    for (use in uses) {
                        val parameter = requireNotNull(ScopeResolver.resolve(use))
                        assertSame(use.ownerBlock(), parameter.scope())
                    }
                } / 1000
            println(
                "Blood inspections for $count functions: declarations=${declarations}us unused=${unused}us lookup=${lookup}us"
            )
        }
        inspect(20)
        repeat(3) { inspect(400) }
    }

    fun testBindingOccurrencesAndEdits() {
        val source =
            """fn run() {
    let used = 1
    let mentioned = 2
    let shown = 3
    let spare = true;
    let r#if = 4
    // mentioned
    let text = "value: ${'$'}shown"
    used + spareOther + r#if
}"""
        val file = myFixture.addFileToProject("uses.blood", source)
        fun removable() =
            file.names().filter { it.kind == "let" && deletableRange(it) != null }.map { it.name }
        assertEquals(listOf("spare"), removable())
        val manager = PsiDocumentManager.getInstance(project)
        val document = requireNotNull(manager.getDocument(file))
        WriteCommandAction.runWriteCommandAction(project) {
            document.setText(source.replace("used + spareOther", "spare"))
            manager.commitDocument(document)
        }
        assertEquals(listOf("used"), removable())
    }

    fun testConflictsRespectBlocksAndNamespaces() {
        myFixture.enableInspections(DeclarationInspection())
        myFixture.configureByText(
            "scopes.blood",
            """
            namespace one
            struct Row {}
            fn read(item: u64) {
                let item = 1
                if true { let item = 2 }
            }
            namespace two
            struct Row {}
            struct Row {}
            fn other(item: u64) { let value = item }
            """
                .trimIndent(),
        )
        val messages = myFixture.doHighlighting().mapNotNull { it.description }
        assertEquals(
            messages.toString(),
            1,
            messages.count { it == "Binding shadows a previous declaration" },
        )
        assertEquals(messages.toString(), 1, messages.count { it == "Duplicate type 'Row'" })
        assertFalse(messages.any { it.startsWith("Duplicate parameter") })
    }

    fun testRepeatedGenericNamesInSignaturesAndBodies() {
        val file =
            myFixture.addFileToProject(
                "generic.blood",
                "fn first<T>(a: T) -> T { a }\nfn second<T>(a: T) -> T { a }",
            )
        val types = file.names().filter { it.name == "T" }
        assertEquals(6, types.size)
        for ((declaration, parameter, result) in types.chunked(3)) {
            assertSame(declaration, parameter.target())
            assertSame(declaration, result.target())
        }
    }
}

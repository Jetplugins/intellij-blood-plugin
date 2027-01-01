package dev.jetplugins.blood

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class EffectInsightTest : BasePlatformTestCase() {
    fun testPropagation() {
        myFixture.enableInspections(EffectInspection())
        val f =
            myFixture.configureByText(
                "use.blood",
                "fn save() needs { std.sys.Fs } fails { std.sys.IoError } {}\nfn caller() { <caret>save()? }",
            )
        assertEquals(2, callEffects(f.names().last()).size)
        myFixture.launchAction(myFixture.findSingleIntention("Declare missing Blood effects"))
        assertTrue(
            f.text,
            f.text.contains("caller() needs { std.sys.Fs } fails { std.sys.IoError }"),
        )
        assertTrue(missingEffects(f.names().last()).isEmpty())
    }

    fun testProvider() {
        myFixture.enableInspections(EffectInspection())
        val f =
            myFixture.configureByText(
                "use.blood",
                "fn save() needs { std.sys.Fs } {}\nfn caller() { <caret>save() }",
            )
        myFixture.launchAction(myFixture.findSingleIntention("Provide isolated test services"))
        assertTrue(f.text, f.text.contains("provide { std.sys.MemFs } { save() }"))
        assertTrue(missingEffects(f.names().last()).isEmpty())
    }

    fun testRepeatedCallsAndInvalidation() {
        val f =
            myFixture.configureByText(
                "repeat.blood",
                "fn read() needs { std.sys.Fs } {}\nfn outer(){ if true { " +
                    "read()\n".repeat(300) +
                    "} }",
            )
        val calls = f.names().filter { it.kind == null && it.text == "read" }
        assertEquals(300, calls.size)
        val effects = callEffects(calls.first())
        for (call in calls) {
            assertSame(effects, callEffects(call))
            assertEquals("outer", CallGraph.owner(call)?.name)
        }
        val doc = myFixture.editor.document
        val i = doc.text.indexOf("Fs")
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            doc.replaceString(i, i + 2, "Clock")
        }
        com.intellij.psi.PsiDocumentManager.getInstance(project).commitDocument(doc)
        assertEquals(listOf("std.sys.Clock"), callEffects(f.names().last())["needs"])
    }

    fun testLibraryAndLogSimulation() {
        val needs = listOf("std.Log", "std.sim.Log")
        assertTrue(testProviders(needs).isEmpty())
        assertEquals(listOf("std.Log.Sim"), testProviders(needs, logSimulation = true))
        val generated =
            serviceTest("record", "", "1", mapOf("needs" to needs), TestScenario.VALUE, true)
        assertTrue(generated.contains("provide { std.Log.Sim }"))
        myFixture.enableInspections(EffectInspection())
        for (bin in
            listOfNotNull(System.getenv("BLOOD_EXAMPLE_COMPILER"), System.getenv("BLOOD_UI_29"))) {
            project.tools().compiler = bin
            try {
                for ((namespace, symbol) in
                    mapOf(
                        "bibtex" to "parse",
                        "epub" to "Metadata",
                        "s3.sigv4" to "Scope",
                        "std.sim.Log" to "events",
                    )) {
                    assertTrue(
                        namespace,
                        project.libraryMembers(namespace).any { it.name == symbol },
                    )
                }
                val f =
                    myFixture.configureByText(
                        "use.blood",
                        "fn record() needs { std.Log, std.sim.Log } {}\nfn caller() { <caret>record() }",
                    )
                myFixture.launchAction(
                    myFixture.findSingleIntention("Provide isolated test services")
                )
                assertTrue(f.text, f.text.contains("provide { std.Log.Sim } { record() }"))
            } finally {
                project.tools().compiler = ""
            }
        }
    }
}

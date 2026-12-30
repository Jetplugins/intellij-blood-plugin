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
}

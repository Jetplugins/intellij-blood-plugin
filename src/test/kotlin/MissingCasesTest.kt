package dev.jetplugins.blood

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class MissingCasesTest : BasePlatformTestCase() {
    fun testMissing() {
        myFixture.enableInspections(MissingCasesInspection())
        myFixture.configureByText(
            "event.blood",
            "enum Event { Idle, Job(u64, str), Error { code: u64 } }\nfn run(e: Event) {\n    <caret>match e { .Idle => {} }\n}",
        )
        myFixture.launchAction(myFixture.findSingleIntention("Add missing match cases"))
        val text = myFixture.file.text
        assertTrue(text, text.contains(".Job(_, _) =>") && text.contains(".Error { .. } =>"))
        assertFalse(
            myFixture.doHighlighting().any { it.description?.startsWith("Missing cases") == true }
        )
    }

    fun testCatchAll() {
        myFixture.enableInspections(MissingCasesInspection())
        myFixture.configureByText(
            "event.blood",
            "enum Event { Idle, Ready }\nfn run(e: Event) { match e { _ => {} } }",
        )
        assertFalse(
            myFixture.doHighlighting().any { it.description?.startsWith("Missing cases") == true }
        )
    }
}

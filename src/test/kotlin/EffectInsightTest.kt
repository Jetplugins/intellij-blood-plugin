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
}

package dev.jetplugins.blood

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RangeTest : BasePlatformTestCase() {
    fun testMonth() {
        myFixture.enableInspections(RangeInspection())
        val src =
            "type Month = u8 where self >= 1 && self <= 12\nfn quarter(m: Month) {}\nfn run(){quarter(12)\nquarter(<caret>13)}"
        myFixture.configureByText("a.blood", src)
        assertEquals(
            1,
            myFixture.doHighlighting().count { it.description == "Month accepts 1..12" },
        )
        myFixture.launchAction(myFixture.findSingleIntention("Use nearest valid value (12)"))
        myFixture.checkResult(src.replace("<caret>13", "12"))
    }

    fun testConservative() {
        assertNull(literalBounds("self > 3 || self < 1"))
        assertEquals(2L..9L, literalBounds("self > 1 && self < 10"))
    }
}

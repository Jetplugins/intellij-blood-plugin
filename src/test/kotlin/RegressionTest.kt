package dev.jetplugins.blood

import junit.framework.TestCase

class RegressionTest : TestCase() {
    fun testDraws() {
        assertEquals(
            listOf(ULong.MAX_VALUE),
            decodeTape("ø_x", "bt1_4_ø_x_2_18446744073709551615").values,
        )
        assertTrue(runCatching { decodeTape("other", "bt1_4_ø_x_0_2") }.isFailure)
    }

    fun testBody() {
        val s =
            """test "bound" (seed: u64, mut t: std.Tape) { if true { let x = "}" } }
fn after() {}"""
        val (offset, body) = regression(s, 0, Repro("a.bound", "", "bt1_7_a.bound_0_2", "", "", ""))
        assertEquals(s.indexOf("\n"), offset)
        assertTrue(body.contains("replaying_strict([2u64])"))
        assertTrue(body.contains("if true"))
        assertFalse(body.contains("after"))
    }
}

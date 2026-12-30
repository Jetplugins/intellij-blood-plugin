package dev.jetplugins.blood

import junit.framework.TestCase

class ControlPickerTest : TestCase() {
    fun testUnique() {
        val s = "v.text(\"Save\") // \"Save\""
        assertEquals("\"Save\"", s.substring(labelRange(s, "Save")!!))
        assertNull(labelRange(s + "\n" + s, "Save"))
        assertNull(labelRange(s, "Other"))
        assertEquals("\"Say \\\"hi\\\"\"", labelLiteral("Say \"hi\""))
        assertTrue(runCatching { labelLiteral("$" + "{call()}") }.isFailure)
    }
}

package dev.jetplugins.blood

import junit.framework.TestCase

class ServiceTest : TestCase() {
    fun testFaults() {
        val effects =
            mapOf(
                "needs" to listOf("std.sys.Fs", "std.sys.Clock"),
                "fails" to listOf("std.sys.IoError"),
            )
        val s = serviceTest("save", "\"/file\", b\"hi\"", "0", effects, TestScenario.RECOVER)
        assertTrue(s.contains("std.sim.SimDisk, std.sys.SimFs, std.sys.Clock.Fixed"))
        assertTrue(s.contains("eio_at: 0"))
        assertTrue(s.contains(")? == 0"))
        assertFalse(serviceTest("f", "", "0", emptyMap(), TestScenario.VALUE).contains("provide"))
        assertTrue(testProviders(listOf("custom.Network")).isEmpty())
    }
}

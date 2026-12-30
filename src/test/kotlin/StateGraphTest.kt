package dev.jetplugins.blood

import junit.framework.TestCase

class StateGraphTest : TestCase() {
    fun testCycles() {
        val steps =
            transitions(
                "FAIL lock\n0. [*] --> Closed\n1. Closed -- open --> Open\n2. Open -- reset --> Closed\n3. Closed -- fail --> Broken"
            )
        assertEquals(listOf("Start", "fail"), shortest(steps, "Broken").map { it.label })
        assertEquals(4, steps.size)
        assertTrue(shortest(steps, "Elsewhere").isEmpty())
    }

    fun testBounded() {
        assertTrue(transitions("BOUNDED lock").isEmpty())
    }
}

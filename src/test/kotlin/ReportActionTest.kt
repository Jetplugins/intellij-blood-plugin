package dev.jetplugins.blood

import junit.framework.TestCase

class ReportActionTest : TestCase() {
    fun testSelected() {
        assertEquals(1, readReports("{\n\"choices\": []\n}").size)
        assertEquals(2, readReports("{\"rows\":[]}\n{\"rows\":[]}").size)
        assertTrue(runCatching { readReports("{}\n{}\n{}") }.isFailure)
    }
}

package dev.jetplugins.blood

import junit.framework.TestCase

class TestReportTest : TestCase() {
    fun testEscaping() {
        val messages =
            TestReport.messages(
                """{"choices":[{"name":"hello.it's [ok]","observation":{"stop":"Failed","detail":"A\nB|C"}}]}"""
            )
        assertEquals(3, messages.size)
        assertTrue(messages[1].contains("testFailed name='hello.it|'s |[ok|]' message='A|nB||C'"))
    }

    fun testNoChoices() {
        assertTrue(TestReport.messages("""{"diagnostics":["error"]}""").isEmpty())
    }

    fun testSuccess() {
        val messages =
            TestReport.messages(
                """{"choices":[{"name":"sample","observation":{"stop":"Complete","stdout":"hello"}}]}"""
            )
        assertTrue(messages[1].contains("testStdOut"))
        assertFalse(messages.any { it.contains("testFailed") })
    }
}

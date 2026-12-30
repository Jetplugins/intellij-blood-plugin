package dev.jetplugins.blood

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class ChangeImpactTest : BasePlatformTestCase() {
    fun testTransitive() {
        val source =
            """namespace hello
fn greet() -> str { "hello" }
fn call() -> str { greet() }
test "greets" { assert call() == "hello" }
"""
        val f = myFixture.configureByText("impact.blood", source)
        val base = affected(f, null).first
        assertTrue(affected(f, base).second.isEmpty())
        val old = base.mapValues { (key, v) ->
            if (key.endsWith(".greet")) v.copy(body = "old") else v
        }
        assertEquals(listOf("Body", "Caller", "Test"), affected(f, old).second.map { it.event })
        assertEquals(
            "Signature",
            diffFunctions(base, base.mapValues { it.value.copy(header = "new") }).values.first(),
        )
        assertEquals("Removed", diffFunctions(base, emptyMap()).values.first())
    }
}

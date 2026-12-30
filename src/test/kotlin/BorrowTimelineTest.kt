package dev.jetplugins.blood

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class BorrowTimelineTest : BasePlatformTestCase() {
    fun testBorrow() {
        val f =
            myFixture.configureByText(
                "life.blood",
                """namespace demo
fn longer(x: str, y: str) -> view str { if x.len() > y.len() { x } else { y } }
fn sample() {
    let name = "orbit"
    let best = longer(name, "sun")
    let _ = move name
    assert best.len() == 5
}
fn next(){ let name = "other" }
""",
            )
        val span = lifetime(f, f.names().first { it.name == "name" })
        assertEquals(
            listOf("Declaration", "Borrow", "Possible conflict", "Last view use"),
            span.events.map { it.event },
        )
        assertEquals("7", span.events.last().where)
    }
}

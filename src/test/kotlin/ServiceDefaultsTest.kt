package dev.jetplugins.blood

import junit.framework.TestCase

class ServiceDefaultsTest : TestCase() {
    fun testLayer() {
        val body =
            """fn greet(who: str = "a,b)", count: u64 = 2) -> str
fn options(mode: Mode = Mode { label: "a", count: 3 }, flags: Pair<u8, u8> = pair(1, 2)) -> u64 fails { Error }"""
        val layer = serviceLayer("Hello", body, "Local")
        assertTrue(layer, layer.contains("fn greet(who: str, count: u64) -> str"))
        assertTrue(
            layer,
            layer.contains("fn options(mode: Mode, flags: Pair<u8, u8>) -> u64 fails { Error }"),
        )
        assertFalse(layer, layer.contains("="))
    }
}

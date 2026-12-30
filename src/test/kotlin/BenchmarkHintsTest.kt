package dev.jetplugins.blood

import com.google.gson.JsonParser
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import junit.framework.TestCase

class BenchmarkHintsTest : TestCase() {
    fun testActualReportShapes() {
        fun parse(s: String) = timingData(JsonParser.parseString(s).asJsonObject)
        val plain =
            parse(
                """{"benchmarks":[{"name":"hello.bench_sum","stats":{"median_ns_per_iter":3,"allocs_per_iter":2}}]}"""
            )
        assertEquals("2.00", benchRows(plain, null).single()[6])
        val old = parse("""{"target":"arm","rows":[{"name":"hello.bench_sum","median_ns":2}]}""")
        val now =
            parse(
                """{"baseline":{"target":"arm","rows":[{"name":"hello.bench_sum","median_ns":3}]}}"""
            )
        assertEquals(
            "3.00 ns · 50.00% slower vs baseline",
            timingHint(benchRows(now, old).single()),
        )
        assertTrue(timingHint(benchRows(old, now).single())!!.contains("faster"))
        assertNull(timingHint(benchRows(plain, old).single()))
    }
}

class BenchmarkRefreshTest : BasePlatformTestCase() {
    fun testRefreshAfterComparison() {
        myFixture.configureByText("bench.blood", "namespace demo\nfn bench_sum() {}")
        restartBenchmarkHints(project)
    }
}

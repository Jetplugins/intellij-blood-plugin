package dev.jetplugins.blood

import java.io.File
import junit.framework.TestCase

class VectorReportTest : TestCase() {
    fun testArmAndIntel() {
        val rows =
            vectorReport(
                """ASM hello.main (main.blood)
; main.blood:7
  10: add v2.4s, v0.4s, v1.4s
  14: movsd xmm1, xmm0
  18: vaddps %ymm1, %ymm2, %ymm3
  1a: call <index_out_of_bounds>
; ../other.blood:15
  1c: brk #1
""",
                File("samples/hello"),
            )
        assertEquals(listOf("SIMD", "SIMD", "Bounds symbol", "Trap"), rows.map { it.event })
        assertEquals(7, rows.first().location?.line)
        assertNull(rows.last().location)
    }
}

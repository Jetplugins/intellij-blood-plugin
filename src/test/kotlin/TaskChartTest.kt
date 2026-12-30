package dev.jetplugins.blood

import com.google.gson.JsonParser
import junit.framework.TestCase

class TaskChartTest : TestCase() {
    fun testRecorded() {
        val r =
            traceRows(
                JsonParser.parseString(
                        """{"choices":[{"observation":{"history":[{"step":1,"kind":{"Fork":{}},"symbol":"send","fiber":3},{"step":3,"kind":"Winner","time_ns":41,"span":{"file":"src/a.blood","line":9,"column":2}},{"step":4,"kind":"Cancel"},{"step":5,"kind":"Cleanup"}]}}]}"""
                    )
                    .asJsonObject
            )
        assertEquals(listOf("Spawn", "Winner", "Cancellation", "Cleanup"), r.map { it.event })
        assertEquals("3", r.first().description)
        assertEquals(9, r[1].location?.line)
        assertTrue(r[1].detail.contains("41 ns"))
        assertFalse(r[2].detail.contains(" ns"))
    }

    fun testPlans() {
        for (mode in listOf("all", "race", "race_ok")) assertEquals(
            2,
            taskScope("$mode { hit(1,2), hit(3,4) }")!!.second.size,
        )
        assertEquals(
            2,
            taskScope(
                    "scope(max_concurrency = 2) {\nlet a = fork { f() }\nlet b = fork { g() }\na.join()\n}"
                )!!
                .second
                .size,
        )
    }

    fun testChooseEvent() = exerciseChart()

    private fun exerciseChart() {
        javax.swing.SwingUtilities.invokeAndWait {
            val chart =
                TaskChart(
                    listOf(InsightRow("Spawn", "1", "source"), InsightRow("Winner", "2", "worker"))
                )
            chart.setSize(520, 104)
            var picked = -1
            chart.chooseEvent = { picked = it }
            val canvas =
                java.awt.image
                    .BufferedImage(520, 104, java.awt.image.BufferedImage.TYPE_INT_RGB)
                    .createGraphics()
            try {
                chart.paint(canvas)
            } finally {
                canvas.dispose()
            }
            val mouse =
                java.awt.event.MouseEvent(
                    chart,
                    java.awt.event.MouseEvent.MOUSE_CLICKED,
                    0,
                    0,
                    476,
                    85,
                    1,
                    false,
                    java.awt.event.MouseEvent.BUTTON1,
                )
            chart.dispatchEvent(mouse)
            assertEquals(1, picked)
        }
    }
}

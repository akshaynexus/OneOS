package com.fahadali.oneos.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class OneiosTelemetryChartsTest {
    @Test fun projectsOnlyChartNumbersAndKeepsMissingSensorsAsGaps() {
        val metrics = """
            {"duration_s":30,"fps":{"samples":[{"t":20,"v":99.5},{"t":0,"v":0},{"t":31,"v":60}]},
            "temp":{"samples":[{"t":10,"soc":75,"case":40,"bat":35},{"t":20,"case":41},{"t":30,"soc":50}]},
            "faults":{"first_panic":"private text"},"config":["identity-secret=private text"]}
        """.trimIndent()
        val charts = requireNotNull(OneiosTelemetryCharts.fromMetrics(metrics))
        assertEquals(listOf(0L, 20L), charts.fps.map { it.seconds })
        assertEquals(listOf(0.0, 99.5), charts.fps.map { it.value })
        assertEquals(listOf(75.0, null, 50.0), charts.soc.map { it.value })
        assertEquals(listOf(40.0, 41.0, null), charts.case.map { it.value })
        assertEquals(listOf(35.0, null, null), charts.battery.map { it.value })
        assertFalse(charts.encode().contains("private text"))
        assertEquals(charts, OneiosTelemetryCharts.fromCache(charts.encode()))
    }

    @Test fun rejectsUnavailableOrInvalidInputWithoutInventingSamples() {
        assertNull(OneiosTelemetryCharts.fromMetrics(null))
        assertNull(OneiosTelemetryCharts.fromMetrics("invalid"))
        assertNull(OneiosTelemetryCharts.fromMetrics("""{"duration_s":0}"""))
        assertNull(OneiosTelemetryCharts.fromMetrics("""{"duration_s":10,"fps":{"samples":[{"t":1,"v":-1}]}}"""))
    }

    @Test fun capsSeriesAtTheRuntimeSampleLimit() {
        val samples = (0..75).joinToString(",") { """{"t":$it,"v":120}""" }
        val metrics = """{"duration_s":100,"fps":{"samples":[$samples]}}"""
        assertEquals(60, requireNotNull(OneiosTelemetryCharts.fromMetrics(metrics)).fps.size)
    }
}

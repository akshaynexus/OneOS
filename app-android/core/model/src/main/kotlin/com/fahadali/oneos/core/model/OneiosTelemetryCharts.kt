package com.fahadali.oneos.core.model

/** Only the numeric chart projection is saved on-device; never keep the report's text or settings. */
data class OneiosTelemetryCharts(
    val durationSeconds: Long,
    val fps: List<Sample>,
    val soc: List<Sample>,
    val case: List<Sample>,
    val battery: List<Sample>,
) {
    data class Sample(val seconds: Long, val value: Double?)

    fun encode(): String {
        fun encodeSeries(samples: List<Sample>): String =
            samples.joinToString(prefix = "[", postfix = "]") { """{"t":${it.seconds},"v":${it.value}}""" }
        return """{"duration_s":$durationSeconds,"fps":${encodeSeries(fps)},"soc":${encodeSeries(soc)},"case":${encodeSeries(case)},"bat":${encodeSeries(battery)}}"""
    }

    companion object {
        private const val MAX_SAMPLES = 60
        private const val MAX_JSON_CHARS = 64 * 1024

        fun fromMetrics(json: String?): OneiosTelemetryCharts? = decode(json, projected = false)

        fun fromCache(json: String?): OneiosTelemetryCharts? = decode(json, projected = true)

        private fun decode(json: String?, projected: Boolean): OneiosTelemetryCharts? {
            if (json.isNullOrBlank() || json.length > MAX_JSON_CHARS) return null
            val root = runCatching { JsonRead.parse(json) as? Map<*, *> }.getOrNull() ?: return null
            val duration = (root["duration_s"] as? Number)?.toLong()?.takeIf { it > 0 } ?: return null
            val fps = (root["fps"] as? Map<*, *>)?.get("samples")
            val temp = (root["temp"] as? Map<*, *>)?.get("samples")
            fun series(name: String, source: Any?, field: String, range: ClosedFloatingPointRange<Double>): List<Sample> {
                val raw = (if (projected) root[name] else source) as? List<*> ?: return emptyList()
                val valueKey = if (projected) "v" else field
                return raw.take(MAX_SAMPLES).mapNotNull { entry ->
                    val point = entry as? Map<*, *> ?: return@mapNotNull null
                    val time = (point["t"] as? Number)?.toLong()?.takeIf { it in 0..duration } ?: return@mapNotNull null
                    val value = (point[valueKey] as? Number)?.toDouble()?.takeIf { it.isFinite() && it in range }
                    Sample(time, value)
                }.sortedBy { it.seconds }.takeIf { points -> points.any { it.value != null } }.orEmpty()
            }
            return OneiosTelemetryCharts(
                duration,
                series("fps", fps, "v", 0.0..10000.0),
                series("soc", temp, "soc", -40.0..200.0),
                series("case", temp, "case", -40.0..200.0),
                series("bat", temp, "bat", -40.0..200.0),
            ).takeIf { it.fps.isNotEmpty() || it.soc.isNotEmpty() || it.case.isNotEmpty() || it.battery.isNotEmpty() }
        }
    }
}

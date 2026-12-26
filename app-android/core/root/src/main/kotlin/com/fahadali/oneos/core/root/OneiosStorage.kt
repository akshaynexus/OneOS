package com.fahadali.oneos.core.root

import com.fahadali.oneos.core.model.JsonRead
import com.fahadali.oneos.core.model.OneiosEngine

/** One measurement from the staged tool. All sizes are bytes except the whole-GiB editor bounds. */
data class OneiosStorage private constructor(
    val used: Long,
    val available: Long,
    val capacity: Long,
    val maximum: Long,
    val hostAvailable: Long,
    val reserve: Long,
    val limit: Long,
    val live: Boolean,
) {
    val minGiB: Long get() = (used.coerceAtLeast(1) - 1) / GIB + 1
    val maxGiB: Long get() = maximum / GIB

    /** A successful tool exit must also acknowledge the value that was requested. */
    fun confirms(operation: String): Boolean = when (operation) {
        "show" -> true
        "auto" -> limit == 0L
        else -> limit > 0L && operation == (limit / GIB).toString()
    }

    /** The launcher gets a canonical integer, never the contents of the text field. */
    fun change(automatic: Boolean, input: String): String? {
        if (live) return null
        if (automatic) return "auto".takeIf { limit != 0L }
        val gib = input.takeIf { s -> s.all { it in '0'..'9' } }?.toLongOrNull() ?: return null
        return gib.toString().takeIf { gib in minGiB..maxGiB && gib * GIB != limit }
    }

    companion object {
        const val GIB = 1L shl 30

        fun supported(status: OneiosStatus?, engine: OneiosEngine): Boolean =
            status != null && status.staged && !status.sessionOpen && !status.checking &&
                status.nativeRootActive && engine == OneiosEngine.IKERNEL && status.ikernelReady

        fun parse(results: List<String>): OneiosStorage? {
            val line = results.singleOrNull()?.takeIf { it.startsWith("storage ") } ?: return null
            val obj = try {
                JsonRead.parse(line.removePrefix("storage ")) as? Map<*, *> ?: return null
            } catch (_: IllegalArgumentException) {
                return null
            }
            fun bytes(key: String) = (obj[key] as? Long)?.takeIf { it >= 0 }
            val report = OneiosStorage(
                bytes("used_bytes") ?: return null,
                bytes("available_bytes") ?: return null,
                bytes("capacity_bytes") ?: return null,
                bytes("max_bytes") ?: return null,
                bytes("host_available_bytes") ?: return null,
                bytes("reserve_bytes") ?: return null,
                bytes("limit_bytes") ?: return null,
                obj["live"] as? Boolean ?: return null,
            )
            return report.takeIf {
                it.capacity - it.used == it.available && it.capacity <= it.maximum && it.limit % GIB == 0L &&
                    it.maximum - it.used == (it.hostAvailable - it.reserve).coerceAtLeast(0)
            }
        }
    }
}

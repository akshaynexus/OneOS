package com.fahadali.oneos.core.root

import com.fahadali.oneos.core.model.OneiosEngine

/** Root's storage show, measured on disk. A review charges shared blocks to the files being kept first. */
data class OneiosUsage(
    val parts: Map<Part, Long>,
    val freeBytes: Long,
    val hostedImageKey: String? = null,
) {
    enum class Part(val id: String) {
        OTHER("other"),
        IMAGE("image"),
        RUNTIME("runtime"),
        HOSTED_DATA("hosted-data"),
        IKERNEL("ikernel"),
        MACOS("remove-macos"),
        DOWNLOADS("downloads"),
        OLD_BUILDS("old-builds"),
        OLD_IOS("old-ios"),
        KERNEL_BACKUP("kernel-backup"),
        GUNYAH("gunyah"),
    }

    val total: Long get() = parts.values.sum()

    /** The app's selected engine can differ from the config (explicit Gunyah or an automatic profile). */
    fun cleanable(status: OneiosStatus, engine: OneiosEngine): List<Pair<Part, Long>> {
        if (!status.staged || status.sessionOpen || status.checking) return emptyList()
        return CLEANABLE.mapNotNull { part ->
            val allowed = when (part) {
                Part.IMAGE -> hostedImageKey != null && status.image != null && status.ready &&
                    OneiosStorage.supported(status, engine) && status.runtime?.placeholder == false
                Part.OLD_IOS -> status.nativeOldCopy
                Part.IKERNEL -> engine != OneiosEngine.IKERNEL && status.engine != OneiosEngine.IKERNEL
                Part.HOSTED_DATA -> engine != OneiosEngine.XNU && status.engine != OneiosEngine.XNU
                Part.MACOS -> !status.macosGuestActive
                Part.GUNYAH -> engine != OneiosEngine.GUNYAH && status.gunyahFiles
                Part.DOWNLOADS, Part.OLD_BUILDS, Part.KERNEL_BACKUP -> true
                else -> false
            }
            parts[part]?.takeIf { allowed && it > 0 }?.let { part to it }
        }
    }

    fun inUse(status: OneiosStatus, engine: OneiosEngine): List<Pair<Part, Long>> {
        val clean = cleanable(status, engine).map { it.first }.toSet()
        return parts.filterKeys { it !in clean }.toList().filter { it.second > 0 }.sortedByDescending { it.second }
    }

    /** A confirmation belongs to these installations and this engine, even if the dialog outlives a switch. */
    data class Selection(
        val usage: OneiosUsage,
        val status: OneiosStatus,
        val engine: OneiosEngine,
        val parts: Set<Part>,
    ) {
        val bytes: Long get() = parts.sumOf { usage.parts[it] ?: 0L }

        fun validFor(current: OneiosStatus, selected: OneiosEngine): Boolean =
            selected == engine && current.engine == status.engine && current.guestOs == status.guestOs &&
                current.nativeBuild == status.nativeBuild && current.image == status.image &&
                parts.isNotEmpty() && usage.cleanable(current, selected).map { it.first }.containsAll(parts)

        /** Plain 'image' is never a valid deletion. Native copies and Gunyah use their own guarded verbs. */
        fun cleanArgs(): List<String> = parts.mapNotNull {
            when (it) {
                Part.IMAGE -> "hosted-image-${requireNotNull(usage.hostedImageKey)}"
                in PLAIN -> it.id
                else -> null
            }
        }
    }

    companion object {
        val CLEANABLE = listOf(
            Part.DOWNLOADS, Part.OLD_BUILDS, Part.OLD_IOS, Part.KERNEL_BACKUP, Part.IMAGE,
            Part.IKERNEL, Part.HOSTED_DATA, Part.MACOS, Part.GUNYAH,
        )
        val PLAIN = setOf(Part.DOWNLOADS, Part.OLD_BUILDS, Part.KERNEL_BACKUP, Part.IKERNEL, Part.HOSTED_DATA, Part.MACOS)
        private val KEY = Regex("[a-f0-9]{64}")

        fun validDelete(id: String): Boolean = PLAIN.any { it.id == id } ||
            (id.startsWith("hosted-image-") && KEY.matches(id.removePrefix("hosted-image-")))

        /** Unknown groups count toward usage but are never accepted as deletion arguments. */
        fun parse(results: List<String>): OneiosUsage? {
            val parts = mutableMapOf<Part, Long>()
            var free: Long? = null
            var key: String? = null
            var total = 0L
            for (line in results) {
                val words = line.split(' ')
                if (words.first() == "storage-hosted") {
                    if (key != null || words.size != 2 || !KEY.matches(words[1])) return null
                    key = words[1]
                    continue
                }
                val kib = words.last().toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 1024 } ?: continue
                val bytes = kib * 1024
                when {
                    words.size == 3 && words[0] == "storage-item" -> {
                        if (bytes > Long.MAX_VALUE - total) return null
                        total += bytes
                        val part = Part.entries.firstOrNull { it.id == words[1] } ?: Part.OTHER
                        parts[part] = (parts[part] ?: 0L) + bytes
                    }
                    words.size == 2 && words[0] == "storage-free" -> {
                        if (free != null) return null
                        free = bytes
                    }
                }
            }
            return if (parts.isEmpty() || free == null) null else OneiosUsage(parts, free, key)
        }
    }
}

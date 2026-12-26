package com.fahadali.oneos.core.model

import java.util.Locale

/**
 * Whether this phone's GPU can run iOS (OneiOS). iKernel, the engine iOS 27 runs on, draws through hardware Metal
 * (metal2vulkan): Metal on the phone's Vulkan driver, which needs a Vulkan 1.3-class GPU with the features and
 * workgroup limits Metal's shaders use. Without it the iKernel GPU host refuses the device and iOS cannot start.
 *
 * [KNOWN] devices and Mali GPUs below Vulkan 1.3 are refused before setup. Vulkan 1.3 alone cannot prove
 * support. For other devices only an explicit Metal capability failure ([metalRefusal]) changes the verdict.
 *
 * Pure JVM: the app reads the facts ([Facts]) and shows the refusal; the rule itself is unit tested.
 */
object OneiosGpuSupport {
    /** OneiOS issue that tracks unsupported GPUs. */
    const val TRACKING_ISSUE = 549

    /** The Vulkan API version hardware Metal (metal2vulkan) needs. */
    const val MIN_VULKAN_MAJOR = 1
    const val MIN_VULKAN_MINOR = 3

    /** Why a GPU is refused; the app picks its translated text by it. */
    enum class Kind {
        /** The iKernel GPU host found no usable GPU device on this driver (`rt-refused-no-device`). */
        NO_DEVICE,

        /** The GPU lacks the Vulkan features or workgroup limits hardware Metal needs. */
        MISSING_FEATURES,

        /** The GPU's Vulkan version is below [MIN_VULKAN_MAJOR].[MIN_VULKAN_MINOR]. */
        OLD_VULKAN,
    }

    /**
     * What the app knows of the GPU, all read without root. [model] is `ro.product.model`, [device] the codename
     * (`ro.product.device`), [soc] `ro.soc.model`, [egl] `ro.hardware.egl` (`mali`, `adreno`, ...), [gpuRenderer] the
     * GL renderer string when the app has one, [vulkanVersion] `FEATURE_VULKAN_HARDWARE_VERSION` as `1.3.0`.
     */
    data class Facts(
        val model: String = "",
        val device: String = "",
        val soc: String = "",
        val egl: String = "",
        val gpuRenderer: String = "",
        val vulkanVersion: String? = null,
    )

    sealed interface Result {
        /** Not a GPU this rule refuses. */
        data object Supported : Result

        /** Nothing known of the GPU, or a Mali GPU with no proof either way: not refused. */
        data object Unknown : Result

        /**
         * Refused: [gpu] names the GPU (and its chip), [kind] says why, [vulkan] is the reported Vulkan version when
         * known, [issue] the OneiOS issue of this phone (null for a GPU refused by the capability rule alone), and
         * [trackingIssue] the issue that tracks Mali support.
         */
        data class Unsupported(
            val gpu: String,
            val kind: Kind,
            val vulkan: String? = null,
            val issue: Int? = null,
            val trackingIssue: Int = TRACKING_ISSUE,
        ) : Result {
            /** Why, in one English sentence part (the job failures and logs; the screens use translated strings). */
            val reason: String
                get() = when (kind) {
                    Kind.NO_DEVICE -> "its driver reports Vulkan ${vulkan ?: "1.3"}, but the iKernel GPU host finds no usable GPU device on it"
                    Kind.MISSING_FEATURES -> "the GPU does not meet the Vulkan requirements for hardware Metal"
                    Kind.OLD_VULKAN -> "it reports Vulkan ${vulkan ?: "below $MIN_VULKAN_MAJOR.$MIN_VULKAN_MINOR"}, " +
                        "below the Vulkan $MIN_VULKAN_MAJOR.$MIN_VULKAN_MINOR hardware Metal needs"
                }

            /** The whole refusal in English: what, why, that iOS cannot run, where it is tracked, and no report. */
            val message: String
                get() = "GPU acceleration is not supported on this device" + (if (gpu.isEmpty()) ". " else " ($gpu). ") +
                    "iOS cannot run here because $reason. OneiOS #$trackingIssue tracks this limitation and no report is needed."
        }
    }

    /** A phone refused by model number prefix or codename, with its GPU and its OneiOS issue. */
    data class Known(
        val modelPrefixes: List<String>,
        val devices: List<String>,
        val label: String,
        val gpu: String,
        val kind: Kind,
        val issue: Int,
    ) {
        fun matches(model: String, device: String): Boolean {
            val m = model.trim().uppercase(Locale.ROOT).removePrefix("SAMSUNG ")
            val d = device.trim().lowercase(Locale.ROOT)
            if (d in devices) return true
            // Some builds expose only the Samsung model code, e.g. A346E or A346E/DS.
            val code = SAMSUNG_MODEL.matchEntire(m)?.groupValues?.get(1) ?: return false
            return "SM-$code" in modelPrefixes
        }
    }

    private val SAMSUNG_MODEL = Regex("""(?:SM[-_ ]?)?([AX]\d{3})(?:[A-Z]1?|0)?(?:/DSN?)?""")

    /** The phones of OneiOS issue #549, refused whatever a probe says. */
    val KNOWN: List<Known> = listOf(
        // OneiOS #507: SM-A155M reported Vulkan 1.3; the iKernel GPU host refused it (rt-refused-no-device).
        Known(listOf("SM-A155"), listOf("a15"), "Galaxy A15", "Mali-G57 MC2, MT6789", Kind.NO_DEVICE, 507),
        // OneiOS #505: Vulkan 1.3 reported; refused the same way.
        Known(emptyList(), listOf("lagos"), "Moto G06", "Mali-G52 MC2, MT6769", Kind.NO_DEVICE, 505),
        // OneiOS #514 (tracker report 90): required GPU features and workgroup limits missing.
        Known(listOf("SM-A165"), listOf("a16"), "Galaxy A16", "Mali-G57 MC2, MT6789", Kind.MISSING_FEATURES, 514),
        // OneiOS #562 / #568 (tracker report 114): Mali-G57 MC2 refused by metal2vulkan-runtime.
        Known(listOf("SM-A175"), listOf("a17"), "Galaxy A17", "Mali-G57 MC2, MT6789", Kind.MISSING_FEATURES, 562),
        // OneiOS #504 (tracker report 83): Vulkan 1.1.
        Known(listOf("SM-A336"), listOf("a33x"), "Galaxy A33", "Mali-G68, Exynos 1280", Kind.OLD_VULKAN, 504),
        Known(listOf("SM-A346"), listOf("a34x"), "Galaxy A34", "Mali-G68 MC4, MT6877", Kind.MISSING_FEATURES, 614),
        Known(listOf("SM-A266"), listOf("a26x"), "Galaxy A26", "Mali-G68, Exynos 1380", Kind.MISSING_FEATURES, 603),
        Known(listOf("SM-X510"), listOf("gts9fewifi"), "Galaxy Tab S9 FE", "Mali-G68, Exynos 1380", Kind.MISSING_FEATURES, 609),
        Known(listOf("SM-X115"), listOf("gta9"), "Galaxy Tab A9", "Mali-G57 MC2", Kind.MISSING_FEATURES, 613),
    )

    /** A preflight or tracker verdict need not name a particular GPU. */
    val METAL_UNSUPPORTED = Result.Unsupported("", Kind.MISSING_FEATURES)

    /** The app's structured device label in a report or upgrade.txt, never text entered in a draft. */
    fun knownReportDevice(label: String): Boolean {
        val identity = label.substringBefore(" · Android")
        val model = identity.substringBefore(" (")
        val device = identity.substringAfterLast(" (").removeSuffix(")")
        return KNOWN.any { it.matches(model, device) }
    }

    private val MARKER = Regex("""(?i)\bONEIOS_GPU_UNSUPPORTED\b""")
    private val LEGACY_METAL_REFUSAL = Regex(
        """(?i)\b(?:hardware Metal preflight failed|metal2vulkan-runtime refused it)\b[^\r\n"]{0,320}?\b""" +
            // Tab A9 (#613) ended in the middle of "floor". Keep the evidence on the same diagnostic line.
            """(?:below the runtime['’]s fl(?:o|oo|oor)?|""" +
            """(?:lacks|missing) (?:required )?(?:VkPhysicalDevice\w*Features\.)?(?:shaderOutputLayer|shaderInt64)|""" +
            """maxComputeWorkGroup(?:Invocations|Size(?:\[[012]\])?) \d+, below \d+)\b""",
    )

    /**
     * The older root wrapper keeps only the first 400 characters, often including noisy driver output.
     * Require the explicit refusal or a capability mismatch in Metal's diagnostic. A failed check alone
     * can mean a timeout, a missing binary or a driver error. Never echo untrusted log text in the verdict.
     */
    fun metalRefusal(vararg evidence: String?): Result.Unsupported? {
        for (text in evidence) {
            if (text.isNullOrBlank()) continue
            if (MARKER.containsMatchIn(text) || LEGACY_METAL_REFUSAL.containsMatchIn(text) ||
                ("GPU acceleration is not supported on this" in text && "OneiOS #$TRACKING_ISSUE" in text)) {
                return METAL_UNSUPPORTED
            }
        }
        return null
    }

    /** Chips whose only GPU is a Mali, for a phone whose `ro.hardware.egl` is empty. Exynos 1480 and up are Xclipse. */
    private val MALI_SOCS = setOf("mt6769", "mt6789", "s5e8825")

    /** The Vulkan version as (major, minor), or null when it is missing or not a version. */
    fun vulkanOf(version: String?): Pair<Int, Int>? {
        val parts = version?.trim()?.split('.') ?: return null
        if (parts.size < 2) return null
        val major = parts[0].toIntOrNull() ?: return null
        val minor = parts[1].toIntOrNull() ?: return null
        return major to minor
    }

    /** Whether [version] is below what hardware Metal needs; null when not known. */
    fun vulkanTooOld(version: String?): Boolean? {
        val (major, minor) = vulkanOf(version) ?: return null
        return major < MIN_VULKAN_MAJOR || (major == MIN_VULKAN_MAJOR && minor < MIN_VULKAN_MINOR)
    }

    /** Whether the facts name a Mali GPU (EGL driver, GL renderer, or a Mali-only chip). */
    fun isMali(f: Facts): Boolean {
        if (f.egl.contains("mali", ignoreCase = true) || f.gpuRenderer.contains("mali", ignoreCase = true)) return true
        val soc = f.soc.trim().lowercase(Locale.ROOT)
        return soc.isNotEmpty() && MALI_SOCS.any { soc.startsWith(it) }
    }

    fun evaluate(f: Facts): Result {
        KNOWN.firstOrNull { it.matches(f.model, f.device) }?.let { k ->
            val vk = vulkanOf(f.vulkanVersion)?.let { "${it.first}.${it.second}" }
            return Result.Unsupported("${k.label}: ${k.gpu}", k.kind, vk, k.issue)
        }
        val mali = isMali(f)
        if (mali && vulkanTooOld(f.vulkanVersion) == true) {
            val (major, minor) = vulkanOf(f.vulkanVersion)!!
            val name = f.gpuRenderer.trim().takeIf { it.contains("mali", ignoreCase = true) } ?: "Mali"
            val gpu = listOf(name, f.soc.trim()).filter { it.isNotEmpty() }.joinToString(", ")
            return Result.Unsupported(gpu, Kind.OLD_VULKAN, "$major.$minor")
        }
        if (mali) return Result.Unknown
        val known = f.egl.isNotBlank() || f.gpuRenderer.isNotBlank() || vulkanOf(f.vulkanVersion) != null
        return if (known) Result.Supported else Result.Unknown
    }

    /** The facts of [d] ([DeviceFacts.vulkanVersion] read by the app's probe). */
    fun of(d: DeviceFacts): Result = evaluate(
        Facts(d.model, d.device, d.socProps.model.ifEmpty { d.soc.model }, d.socProps.egl, "", d.vulkanVersion),
    )

    /** The refusal of [d], or null when its GPU is not refused. */
    fun unsupported(d: DeviceFacts): Result.Unsupported? = of(d) as? Result.Unsupported
}

package com.fahadali.oneos.session

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.fahadali.oneos.R
import com.fahadali.oneos.core.device.PropReader
import com.fahadali.oneos.core.model.OneiosGpuSupport
import com.fahadali.oneos.core.root.OneiosStatus

/**
 * This phone's GPU verdict for iOS ([OneiosGpuSupport]; OneiOS issue #549): read once without root (the model, the
 * codename, the chip, `ro.hardware.egl` and Android's Vulkan version) and kept, since the GPU does not change while
 * the app runs. A refused GPU stops every OneiOS setup step and switch before anything is staged, and the tracker
 * report flows show the explanation instead of sending a report.
 */
object OneiosGpu {
    @Volatile private var cached: OneiosGpuSupport.Result? = null
    @Volatile private var preflight: OneiosGpuSupport.Result.Unsupported? = null

    fun facts(ctx: Context): OneiosGpuSupport.Facts {
        val props = PropReader()
        val vulkan = runCatching {
            ctx.applicationContext.packageManager.systemAvailableFeatures
                .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
                ?.version?.takeIf { it > 0 }
                ?.let { v -> "${(v ushr 22) and 0x3ff}.${(v ushr 12) and 0x3ff}.${v and 0xfff}" }
        }.getOrNull()
        return OneiosGpuSupport.Facts(
            model = props.first("ro.product.model", "ro.product.vendor.model").ifEmpty { Build.MODEL.orEmpty() },
            device = props.first("ro.product.device", "ro.product.vendor.device").ifEmpty { Build.DEVICE.orEmpty() },
            soc = props.get("ro.soc.model").ifEmpty { Build.SOC_MODEL.orEmpty() },
            egl = props.get("ro.hardware.egl"),
            vulkanVersion = vulkan,
        )
    }

    fun support(ctx: Context): OneiosGpuSupport.Result =
        cached ?: runCatching { OneiosGpuSupport.evaluate(facts(ctx)) }.getOrDefault(OneiosGpuSupport.Result.Unknown).also { cached = it }

    // A new check (including a changed runtime or driver) supersedes the previous Metal verdict.
    // Only current root replies can set it. Old reports and user-entered text are never device facts.
    fun checked(status: OneiosStatus) {
        if (!status.checking) preflight = OneiosGpuSupport.metalRefusal(status.notReady)
    }

    fun switchFailed(reason: String?) {
        OneiosGpuSupport.metalRefusal(reason)?.let { preflight = it }
    }

    /** The refusal, or null when this phone's GPU is not refused. */
    fun unsupported(ctx: Context): OneiosGpuSupport.Result.Unsupported? =
        support(ctx) as? OneiosGpuSupport.Result.Unsupported ?: preflight

    /** The refusal from the last read only (never reads; for the main thread before the first check). */
    fun unsupportedCached(): OneiosGpuSupport.Result.Unsupported? = cached as? OneiosGpuSupport.Result.Unsupported ?: preflight

    /** The refusal in the app's language: what, why, that iOS cannot run, where it is tracked, and that no report is needed. */
    fun message(ctx: Context, u: OneiosGpuSupport.Result.Unsupported): String {
        if (u.gpu.isEmpty()) return ctx.getString(R.string.oneios_gpu_runtime_message, u.trackingIssue)
        val why = when (u.kind) {
            OneiosGpuSupport.Kind.NO_DEVICE -> ctx.getString(R.string.oneios_gpu_reason_no_device, u.vulkan ?: "1.3")
            OneiosGpuSupport.Kind.MISSING_FEATURES -> ctx.getString(R.string.oneios_gpu_reason_features)
            OneiosGpuSupport.Kind.OLD_VULKAN -> ctx.getString(R.string.oneios_gpu_reason_vulkan, u.vulkan ?: "?")
        }
        return ctx.getString(R.string.oneios_gpu_unsupported_message, u.gpu, why, u.trackingIssue)
    }
}

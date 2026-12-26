package com.fahadali.oneos.ui

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.fahadali.oneos.R
import com.fahadali.oneos.core.model.OneiosEngine
import com.fahadali.oneos.core.model.Units
import com.fahadali.oneos.core.root.OneiosStatus
import com.fahadali.oneos.core.root.OneiosStorage
import com.fahadali.oneos.core.root.OneiosUsage
import com.fahadali.oneos.core.root.OneiosUsage.Part
import com.fahadali.oneos.session.OneiosJob
import com.fahadali.oneos.session.OneiosUsageJob

/** Storage is also accessible from Free up space, without opening the iOS screen first. */
class OneiosUsageDialog : DialogFragment() {
    private var unsubscribe: (() -> Unit)? = null
    private var confirmation: AlertDialog? = null
    private var reviewing = false
    private val picked = linkedSetOf<Part>()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = AlertDialog.Builder(requireContext())
        val view = LayoutInflater.from(builder.context).inflate(R.layout.dialog_oneios_usage, null)
        if (savedInstanceState == null || OneiosUsageJob.state == OneiosUsageJob.State()) {
            OneiosUsageJob.load(requireContext())
        } else {
            savedInstanceState.getStringArrayList(PICKED)?.mapNotNullTo(picked) { id -> Part.entries.firstOrNull { it.id == id } }
            reviewing = savedInstanceState.getBoolean(REVIEWING)
        }
        val dialog = builder.setTitle(R.string.oneios_storage_title).setView(view)
            .setNegativeButton(R.string.oneios_usage_close, null)
            .setPositiveButton(R.string.oneios_menu_check_again, null).create()
        view.findViewById<View>(R.id.usage_limit).setOnClickListener {
            OneiosStorageDialog().show(parentFragmentManager, "oneios-storage")
            dismiss()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (OneiosUsageJob.state.usage == null) {
                    OneiosUsageJob.load(requireContext())
                } else if (!OneiosJob.canStart()) {
                    OneiosErrors.busy(requireActivity(), R.string.oneios_storage_title)
                } else if (picked.isNotEmpty()) {
                    reviewing = true
                    OneiosUsageJob.load(requireContext(), picked.toSet())
                }
            }
        }
        return dialog
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(PICKED, ArrayList(picked.map { it.id }))
        outState.putBoolean(REVIEWING, reviewing)
    }

    override fun onStart() {
        super.onStart()
        val dialog = requireDialog() as AlertDialog
        unsubscribe = OneiosUsageJob.observe { state ->
            val usage = state.usage
            dialog.findViewById<ProgressBar>(R.id.usage_progress)!!.visibility = if (state.busy) View.VISIBLE else View.GONE
            dialog.findViewById<View>(R.id.usage_parts)!!.visibility = if (usage != null) View.VISIBLE else View.GONE
            val summary = usage?.let { getString(R.string.oneios_usage_total, Units.bytes(it.total), Units.bytes(it.freeBytes)) }
            dialog.findViewById<TextView>(R.id.usage_status)!!.text =
                listOfNotNull(state.message, summary).joinToString("\n").ifEmpty { getString(R.string.oneios_storage_reading) }
            if (usage != null && state.status != null && state.engine != null) {
                bind(dialog, usage, state.status, state.engine)
            }
            button(dialog)
            if (!state.busy && reviewing && confirmation == null) {
                val review = state.review
                if (review != null && review.parts == picked) confirm(review) else reviewing = false
            }
        }
    }

    private fun bind(dialog: AlertDialog, usage: OneiosUsage, st: OneiosStatus, engine: OneiosEngine) {
        dialog.findViewById<View>(R.id.usage_limit)!!.visibility =
            if (OneiosStorage.supported(st, engine)) View.VISIBLE else View.GONE
        dialog.findViewById<TextView>(R.id.usage_in_use)!!.text =
            usage.inUse(st, engine).joinToString("\n") { (part, bytes) ->
                getString(R.string.oneios_usage_row, label(part, st, inUse = true), Units.bytes(bytes))
            }
        val items = usage.cleanable(st, engine)
        dialog.findViewById<TextView>(R.id.usage_mismatch)!!.apply {
            visibility = View.VISIBLE
            setText(
                if (engine == OneiosEngine.IKERNEL && st.image != null && items.none { it.first == Part.IMAGE })
                    R.string.oneios_usage_image_protected
                else R.string.oneios_usage_physical,
            )
        }
        picked.retainAll(items.map { it.first }.toSet())
        val list = dialog.findViewById<LinearLayout>(R.id.usage_items)!!
        list.removeAllViews()
        for ((part, bytes) in items) {
            val row = LayoutInflater.from(dialog.context).inflate(R.layout.row_oneios_usage, list, false)
            val box = row.findViewById<CheckBox>(R.id.usage_item)
            // The rows share one layout. Android must not restore one row's tick into the others.
            box.isSaveEnabled = false
            box.text = getString(R.string.oneios_usage_row, label(part, st, inUse = false), Units.bytes(bytes))
            box.isChecked = part in picked
            box.setOnCheckedChangeListener { _, on ->
                if (on) picked += part else picked -= part
                button(dialog)
            }
            row.findViewById<TextView>(R.id.usage_item_about).setText(about(part))
            list.addView(row)
        }
        dialog.findViewById<View>(R.id.usage_none)!!.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun button(dialog: AlertDialog) {
        val state = OneiosUsageJob.state
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            setText(if (state.usage == null) R.string.oneios_menu_check_again else R.string.oneios_usage_review)
            isEnabled = !state.busy && (state.usage == null || picked.isNotEmpty())
        }
    }

    private fun confirm(selection: OneiosUsage.Selection) {
        val text = selection.parts.joinToString("\n\n") { part ->
            val bytes = Units.bytes(selection.usage.parts.getValue(part))
            getString(R.string.oneios_usage_row, label(part, selection.status, inUse = false), bytes) + "\n" + getString(about(part))
        }
        confirmation = AlertDialog.Builder(requireContext()).setTitle(R.string.oneios_usage_confirm)
            .setMessage(text + "\n\n" + getString(R.string.oneios_usage_confirm_line))
            .setOnCancelListener { reviewing = false }
            .setNegativeButton(android.R.string.cancel) { _, _ -> reviewing = false }
            .setPositiveButton(getString(R.string.oneios_usage_free, Units.bytes(selection.bytes))) { _, _ ->
                reviewing = false
                picked.clear()
                OneiosUsageJob.delete(requireContext(), selection)
            }.show().apply { setOnDismissListener { if (confirmation === this) confirmation = null } }
    }

    override fun onStop() {
        unsubscribe?.invoke()
        unsubscribe = null
        confirmation?.dismiss()
        confirmation = null
        super.onStop()
    }

    private fun label(part: Part, st: OneiosStatus, inUse: Boolean): String = when (part) {
        Part.OTHER -> getString(R.string.oneios_usage_kept)
        Part.IMAGE -> st.image?.let { img ->
            getString(R.string.oneios_usage_image_hosted, "${img.version} (${img.build})")
        } ?: getString(R.string.oneios_usage_image)
        Part.RUNTIME -> getString(R.string.oneios_usage_runtime)
        Part.HOSTED_DATA -> getString(if (inUse) R.string.oneios_usage_hosted_data else R.string.oneios_usage_hosted_data_unused)
        Part.IKERNEL -> {
            val ver = st.nativeVersion?.let { v -> "$v (${st.nativeBuild})" }
            when {
                inUse && ver != null -> getString(R.string.oneios_usage_ikernel_version, ver)
                inUse -> getString(R.string.oneios_usage_ikernel)
                ver != null -> getString(R.string.oneios_usage_ikernel_unused_version, ver)
                else -> getString(R.string.oneios_usage_ikernel_unused)
            }
        }
        Part.DOWNLOADS -> getString(R.string.oneios_usage_downloads)
        Part.OLD_BUILDS -> getString(R.string.oneios_usage_old_builds)
        Part.OLD_IOS -> getString(if (inUse) R.string.oneios_usage_reserved else R.string.oneios_usage_old_ios)
        Part.KERNEL_BACKUP -> getString(R.string.oneios_usage_kernel)
        Part.MACOS -> getString(R.string.oneios_usage_macos)
        Part.GUNYAH -> getString(R.string.oneios_usage_gunyah)
    }

    private fun about(part: Part): Int = when (part) {
        Part.IMAGE -> R.string.oneios_usage_remove_hosted
        Part.DOWNLOADS -> R.string.oneios_usage_cache_detail
        Part.OLD_BUILDS -> R.string.oneios_usage_old_builds_detail
        Part.OLD_IOS -> R.string.oneios_usage_old_ios_line
        Part.KERNEL_BACKUP -> R.string.oneios_usage_kernel_line
        Part.IKERNEL -> R.string.oneios_usage_remove_native
        Part.HOSTED_DATA -> R.string.oneios_usage_hosted_data_line
        Part.MACOS -> R.string.oneios_usage_macos_line
        Part.GUNYAH -> R.string.oneios_usage_gunyah_line
        else -> error("Protected iOS files")
    }

    private companion object {
        const val PICKED = "picked"
        const val REVIEWING = "reviewing"
    }
}

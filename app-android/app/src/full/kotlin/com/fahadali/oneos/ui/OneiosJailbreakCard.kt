package com.fahadali.oneos.ui

import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import com.fahadali.oneos.R
import com.fahadali.oneos.core.model.OneiosJailbreak.Option
import com.fahadali.oneos.session.OneiosConfJob
import dev.oneuiproject.oneui.widget.SwitchItemView

/** Native iOS only. The root script reads installation facts alongside the existing conf reply. */
internal fun OneiosSwitchesActivity.jailbreakCard(
    column: LinearLayout, c: OneiosConfJob.State, canWrite: Boolean, rebind: () -> Unit,
) {
    val show = c.show ?: return
    val card = PrebootCards.section(column, getString(R.string.oneios_jb_title))
    val files = c.jailbreak
    val root = show.set["ikernel-root"].orEmpty().trimEnd('/')
    if (root.isNotEmpty() && root != "/data/ikernel-root") {
        PrebootCards.row(card, getString(R.string.oneios_jb_custom_root))
        return
    }
    if (!c.tool || !Option.ENVIRONMENT.supported(c.catalog)) {
        PrebootCards.row(card, getString(R.string.oneios_jb_old_runtime))
        if (!c.bundledJailbreak) {
            PrebootCards.row(card, getString(R.string.oneios_jb_computer), chevron = true) { showJailbreakSetup() }
        }
        return
    }
    if (files == null) {
        PrebootCards.row(card, getString(R.string.oneios_jb_unknown), getString(R.string.oneios_switches_reload),
            chevron = true, enabled = !c.busy) { OneiosConfJob.load(this) }
        return
    }
    val setup = getString(when {
        !c.bundledJailbreak -> R.string.oneios_jb_computer
        files.bootstrap -> R.string.oneios_jb_refresh
        else -> R.string.oneios_jb_setup
    })
    PrebootCards.row(card, getString(if (files.bootstrap) R.string.oneios_jb_installed else R.string.oneios_jb_absent),
        getString(if (files.sileo) R.string.oneios_jb_present else R.string.oneios_jb_missing))
    PrebootCards.row(card, setup, getString(R.string.oneios_jb_apps),
        chevron = true, enabled = !c.bundledJailbreak || canWrite) {
        if (!c.bundledJailbreak) showJailbreakSetup()
        else AlertDialog.Builder(this).setTitle(setup)
            .setMessage(if (files.bootstrap) R.string.oneios_jb_refresh_prompt else R.string.oneios_jb_install_prompt)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (files.bootstrap) R.string.oneios_jb_update else R.string.oneios_jb_install) { _, _ ->
                if (OneiosConfJob.state === c) OneiosConfJob.installJailbreak(this)
            }.show()
    }
    if (files.safeMode) {
        PrebootCards.row(card, getString(R.string.oneios_jb_safe), getString(R.string.oneios_jb_safe_hint))
    }
    val environment = files.setting(Option.ENVIRONMENT, show)
    val tweaks = files.setting(Option.TWEAKS, show)
    fun confirm(option: Option, name: String) {
        val prompt = when {
            option == Option.TWEAKS && environment.fromMarker -> R.string.oneios_jb_confirm_marker_tweaks
            option == Option.TWEAKS -> R.string.oneios_jb_confirm_tweaks
            tweaks.on -> R.string.oneios_jb_confirm_saved
            else -> R.string.oneios_jb_confirm
        }
        AlertDialog.Builder(this).setTitle(name).setMessage(prompt)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.oneios_jb_turn_on) { _, _ ->
                if (OneiosConfJob.state === c) OneiosConfJob.change(this, files.enable(option, show))
            }
            .setOnDismissListener { if (!isDestroyed) rebind() }
            .show()
    }
    val pending = tweaks.on && environment.fromMarker && !files.safeMode && files.bootstrap
    for (option in Option.entries) {
        if (!option.supported(c.catalog)) continue
        val isEnvironment = option == Option.ENVIRONMENT
        val setting = if (isEnvironment) environment else tweaks
        val name = getString(if (isEnvironment) R.string.oneios_jb_enable else R.string.oneios_jb_tweaks)
        val hint = when {
            !files.bootstrap -> R.string.oneios_jb_setup_hint
            isEnvironment -> R.string.oneios_jb_enable_hint
            files.safeMode -> R.string.oneios_jb_paused
            !environment.on -> R.string.oneios_jb_requires
            pending -> R.string.oneios_jb_pending
            else -> R.string.oneios_jb_tweaks_hint
        }
        val summary = listOfNotNull(
            getString(R.string.oneios_jb_marker).takeIf { setting.fromMarker }, getString(hint),
        ).joinToString(" ")
        val row = SwitchItemView(this).apply {
            showTopDivider = true
            title = name
            summaryOn = summary
            summaryOff = summary
            isChecked = setting.on
            isEnabled = canWrite && setting.canChange
            contentDescription = listOf(name, summary).joinToString(", ")
        }
        row.onCheckedChangedListener = { _: Int, on: Boolean ->
            if (!on) {
                OneiosConfJob.change(this, listOf(option.change(false)))
            } else {
                confirm(option, name)
            }
        }
        card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (pending && !isEnvironment) {
            PrebootCards.row(card, getString(R.string.oneios_jb_apply_tweaks), chevron = true, enabled = canWrite) {
                confirm(option, name)
            }
        }
    }
}

private fun OneiosSwitchesActivity.showJailbreakSetup() {
    val commands = getString(R.string.oneios_jb_commands)
    val title = getString(R.string.oneios_jb_setup)
    AlertDialog.Builder(this).setTitle(title).setMessage(getString(R.string.oneios_jb_instructions, commands))
        .setPositiveButton(R.string.oneios_jb_copy) { _, _ ->
            OneiosErrors.copyContent(this, title, commands, R.string.oneios_jb_copied)
        }.setNegativeButton(R.string.setup_close, null).show()
}

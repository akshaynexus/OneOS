package com.fahadali.oneos.ui

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import com.fahadali.oneos.R
import dev.oneuiproject.oneui.layout.ToolbarLayout

/** Keep the return instructions available offline, including before root has answered. */
class OneiosHelpActivity : EdgeToEdgeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_oneios_screen)
        val toolbar = findViewById<ToolbarLayout>(R.id.oneios_toolbar)
        OneiosScreens.setUp(this, toolbar, getString(R.string.oneios_help))
        applyEdgeToEdgeInsets(toolbar)
        val column = findViewById<LinearLayout>(R.id.oneios_column)

        val back = PrebootCards.section(column, getString(R.string.oneios_back))
        PrebootCards.row(back, getString(R.string.home_sheet_back_keys), getString(R.string.oneios_back_keys_line),
            icon = R.drawable.ic_home_back_keys)
        PrebootCards.row(back, getString(R.string.oneios_back_starting), getString(R.string.oneios_back_starting_line))
        PrebootCards.row(back, getString(R.string.oneios_back_by_itself), getString(R.string.oneios_back_by_itself_line))
        PrebootCards.row(back, getString(R.string.oneios_back_stuck), getString(R.string.oneios_back_stuck_line),
            icon = R.drawable.ic_home_back_power)

        val trouble = PrebootCards.section(column, getString(R.string.oneios_help_trouble))
        PrebootCards.row(trouble, getString(R.string.oneios_help_setup), getString(R.string.oneios_help_setup_line))
        PrebootCards.row(trouble, getString(R.string.oneios_help_switch), getString(R.string.oneios_help_switch_line))
        if (OneiosStepRow.state(this).status?.nativeIosActive == true) {
            PrebootCards.row(trouble, getString(R.string.oneios_help_tweaks), getString(R.string.oneios_help_tweaks_line),
                chevron = true) { startActivity(OneiosSwitchesActivity.intent(this)) }
        }

        val tools = PrebootCards.section(column, getString(R.string.oneios_help_tools))
        PrebootCards.row(tools, getString(R.string.oneios_checks), getString(R.string.oneios_checks_line),
            chevron = true, icon = R.drawable.ic_oneos_check_root) { startActivity(OneiosChecksActivity.intent(this)) }
        PrebootCards.row(tools, getString(R.string.oneios_reporting_title), getString(R.string.oneios_help_reports_line),
            chevron = true, icon = R.drawable.ic_oneos_row_last_time) { startActivity(OneiosReportsActivity.intent(this)) }
        findViewById<Button>(R.id.oneios_primary).apply {
            setText(R.string.oneios_logs)
            setOnClickListener { startActivity(OneiosLogsActivity.intent(this@OneiosHelpActivity)) }
        }
    }
}

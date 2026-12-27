package com.fahadali.oneos.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.Toolbar
import com.fahadali.oneos.R
import com.fahadali.oneos.core.model.OneiosFix
import com.fahadali.oneos.core.model.OneiosPlain
import com.fahadali.oneos.core.model.OneiosSwitchTrace.Phase
import com.fahadali.oneos.core.model.OneiosSystem
import com.fahadali.oneos.core.root.OneiosFlow
import com.fahadali.oneos.core.root.OneiosSteps
import com.fahadali.oneos.session.OneiosJob

/**
 * Switching to iOS (docs/oneios.md, "In the app"): the current attempt's checklist
 * while [OneiosJob.switch] runs: this build's session scripts staged, then
 * root's `switch` with its preflight. It says what happens and, once more before One UI closes, how
 * to come back. Once root has started the switch One UI's framework stops and this app with it; a
 * refusal comes back here in plain words with its fix. After launch the script runs independently.
 * The live log follows its second preflight, native preparation and handoff until One UI stops.
 */
class OneiosSwitchActivity : EdgeToEdgeActivity() {
    private var unsubscribe: (() -> Unit)? = null
    private var shownResult = false
    private val console = OneiosSwitchConsole(this)
    private val rows = mutableMapOf<Phase, View>()
    private val marks = mutableMapOf<Phase, OneiosSteps.State>()
    private lateinit var logMenu: android.view.MenuItem
    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (!isDestroyed && console.render()) ticker.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_oneios_switch)
        findViewById<View>(R.id.boot_window).setOnApplyWindowInsetsListener { root, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val status = OneiosJob.state.status
        val mac = status?.macosGuestActive == true
        findViewById<OsArtworkView>(R.id.boot_artwork).bindArtwork(if (mac) R.drawable.os_onemacos else R.drawable.os_oneios)
        val card = PrebootCards.section(findViewById<LinearLayout>(R.id.oneios_switch_steps), gap = false)
        for (phase in Phase.entries) {
            rows[phase] = OneiosStepRow.addParts(card, OneiosSteps.State.WAITING, getString(phaseTitle(phase)))
        }
        findViewById<Toolbar>(R.id.boot_toolbar).apply {
            setNavigationIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_back)
            setNavigationContentDescription(androidx.appcompat.R.string.abc_action_bar_up_description)
            title = if (mac) getString(R.string.onemacos_title) else OneiosSystem.shortName(status?.bootVersion)
            setNavigationOnClickListener { leave() }
            logMenu = menu.add(R.string.oneios_console_full).setOnMenuItemClickListener {
                console.fullLog()
                true
            }
            logMenu.isVisible = false
        }
        findViewById<Button>(R.id.boot_cancel).setOnClickListener {
            if (OneiosJob.state.failure != null) leave() else {
                console.reconnectIfPaused()
                console.show()
                ticker.removeCallbacks(tick)
                ticker.post(tick)
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })
    }

    private fun phaseTitle(phase: Phase) = when (phase) {
        Phase.CHECK -> R.string.oneios_phase_check
        Phase.PREPARE -> R.string.oneios_phase_prepare
        Phase.ARM_RETURN -> R.string.oneios_phase_return
        Phase.CLOSE_ANDROID -> R.string.oneios_phase_close
        Phase.LAUNCH -> R.string.oneios_phase_launch
    }

    /** No inferred percentage. Only rebind a row when the current attempt changes its state. */
    internal fun showPhase(current: Phase, failed: Boolean, launched: Boolean = false, paused: Boolean = false) {
        for ((phase, row) in rows) {
            val state = when {
                launched || phase < current -> OneiosSteps.State.DONE
                phase > current -> OneiosSteps.State.WAITING
                failed -> OneiosSteps.State.FAILED
                paused -> OneiosSteps.State.WAITING
                else -> OneiosSteps.State.RUNNING
            }
            if (marks.put(phase, state) == state) continue
            val line = when (state) {
                OneiosSteps.State.RUNNING -> getString(R.string.oneios_phase_now, phase.ordinal + 1, Phase.entries.size)
                OneiosSteps.State.FAILED -> getString(R.string.oneios_console_stopped)
                else -> null
            }
            OneiosStepRow.bindParts(row, state, getString(phaseTitle(phase)), line, null, null, null, null, null)
        }
    }

    override fun onStart() {
        super.onStart()
        unsubscribe = OneiosJob.observe { s -> bind(s) }
    }

    override fun onStop() {
        ticker.removeCallbacks(tick)
        console.stop()
        unsubscribe?.invoke()
        unsubscribe = null
        super.onStop()
    }

    override fun onDestroy() {
        console.close()
        super.onDestroy()
    }

    private fun bind(s: OneiosJob.State) {
        val switching = s.job == OneiosFlow.Job.SWITCH
        ticker.removeCallbacks(tick)
        logMenu.isVisible = s.switchAttempt != null
        val live = switching || (s.last == OneiosFlow.Job.SWITCH && s.failure == null)
        findViewById<Button>(R.id.boot_cancel).setText(if (live) R.string.oneios_console_title else R.string.setup_close)
        if (live) {
            console.bind(s)
            ticker.postDelayed(tick, 1000)
        } else if (s.failure != null) {
            console.close()
            showPhase(Phase.CHECK, failed = true)
            findViewById<View>(R.id.boot_spinner).visibility = View.GONE
            findViewById<TextView>(R.id.boot_status).text = s.flow.problem?.title ?: getString(R.string.oneios_step_state_failed)
        }
        if (s.busy || shownResult) return
        if (s.last != OneiosFlow.Job.SWITCH) {
            finish()
            return
        }
        val problem = s.flow.problem?.takeIf { s.failure != null }
        if (problem != null) {
            shownResult = true
            // Only advertise a direct action when it can actually run here. Pickers, engine
            // changes and removal keep the OneiOS page's own prompts and confirmations.
            val action = when (problem.fix) {
                OneiosFix.NONE -> null
                OneiosFix.SESSION_LOGS -> OneiosErrors.Action(getString(R.string.oneios_logs)) {
                    startActivity(OneiosLogsActivity.intent(this))
                    finish()
                }
                OneiosFix.CHECK_AGAIN -> OneiosPlain.editableLine(problem.detail)?.takeIf {
                    s.status?.sessionOpen != true && s.status?.sessionReturning != true
                }?.let { line ->
                    OneiosErrors.Action(getString(R.string.oneios_switches_edit)) {
                        startActivity(OneiosConfEditActivity.intent(this, line))
                        finish()
                    }
                } ?: OneiosErrors.Action(getString(R.string.oneios_menu_check_again)) {
                    OneiosJob.refresh(this)
                    finish()
                }
                OneiosFix.REPAIR_IKERNEL -> OneiosErrors.Action(requireNotNull(problem.fixLabel)) {
                    OneiosJob.repairIkernel(this)
                    finish()
                }
                else -> OneiosErrors.Action(getString(R.string.oneios_error_open)) {
                    startActivity(OneiosActivity.intent(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    finish()
                }
            }
            val extra = listOfNotNull(
                getString(R.string.oneios_switch_refused_tail),
                getString(R.string.oneios_repair_ikernel_about).takeIf { problem.fix == OneiosFix.REPAIR_IKERNEL },
            ).joinToString("\n\n")
            OneiosErrors.show(this, OneiosErrors.root(this, s, problem), action, extra, onClose = { finish() })
        }
    }

    private fun leave() {
        if (OneiosJob.state.job == OneiosFlow.Job.SWITCH) {
            android.widget.Toast.makeText(this, R.string.boot_cannot_cancel_line, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        finish()
    }

    companion object {
        fun intent(ctx: Context): Intent = Intent(ctx, OneiosSwitchActivity::class.java)
    }
}

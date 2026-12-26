package com.fahadali.oneos.ui

import android.app.Application
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModelProvider
import com.fahadali.oneos.R
import com.fahadali.oneos.session.OneosLegacyReader
import com.fahadali.oneos.session.OneosMigration
import com.fahadali.oneos.session.OneosMigration.Choice
import com.fahadali.oneos.session.OneosMigration.Outcome

/** Survive rotation, but never persist approval to remove an app or automatically retry an import. */
internal class OneosMigrationModel(app: Application) : AndroidViewModel(app) {
    data class State(val choice: Choice? = null, val outcome: Outcome? = null) {
        val busy get() = choice != null && outcome == null
    }

    val offered = OneosMigration.offer(app)
    val state = MutableLiveData(State())

    fun choose(choice: Choice) {
        val old = offered ?: return
        val current = checkNotNull(state.value)
        if (current.busy || current.outcome !in listOf(null, Outcome.FAILED, Outcome.EMPTY)) return
        state.value = State(choice)
        Thread({
            val result = OneosMigration.choose(getApplication(), old, choice)
            state.postValue(State(choice, result))
        }, "oneios-import").start()
    }

    fun canRemove(): Boolean {
        val current = state.value ?: return false
        return current.choice == Choice.MOVE &&
            OneosMigration.canRemove(getApplication(), offered ?: return false, current.outcome ?: return false)
    }
}

class OneosMigrationDialog : DialogFragment() {
    private val model by lazy { ViewModelProvider(this)[OneosMigrationModel::class.java] }
    private val uninstall = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Cancellation leaves the review available for a retry or an explicit Keep OneOS.
        if (!model.canRemove()) dismissAllowingStateLoss()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = AlertDialog.Builder(requireContext())
        val content = LayoutInflater.from(builder.context).inflate(R.layout.dialog_oneos_migration, null)
        val dialog = builder.setTitle(R.string.oneos_migration_title).setView(content)
            .setPositiveButton(R.string.oneos_migration_continue, null)
            .setNegativeButton(R.string.oneos_migration_skip, null)
            .create()
        val choices = content.findViewById<RadioGroup>(R.id.oneos_migration_choices)
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                when {
                    model.state.value?.outcome == Outcome.REVIEW_MOVE -> reviewRemoval()
                    choices.checkedRadioButtonId == R.id.oneos_migration_move -> model.choose(Choice.MOVE)
                    else -> model.choose(Choice.COPY)
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                if (model.state.value?.outcome == Outcome.REVIEW_MOVE) dismiss() else model.choose(Choice.SKIP)
            }
        }
        model.state.observe(this) { state ->
            if (model.offered == null) {
                dismissAllowingStateLoss()
                return@observe
            }
            when (state.outcome) {
                Outcome.SKIPPED, Outcome.ALREADY_DONE -> dismissAllowingStateLoss()
                Outcome.COPIED -> finish(R.string.oneos_migration_copied)
                Outcome.KEPT_NEWER -> finish(R.string.oneos_migration_conflict)
                else -> render(dialog, state)
            }
        }
        return dialog
    }

    private fun render(dialog: AlertDialog, state: OneosMigrationModel.State) {
        val review = state.outcome == Outcome.REVIEW_MOVE
        val skip = state.choice == Choice.SKIP
        val retry = state.outcome == Outcome.EMPTY || state.outcome == Outcome.FAILED
        isCancelable = !state.busy
        dialog.setTitle(if (review) R.string.oneos_migration_remove_title else R.string.oneos_migration_title)
        dialog.findViewById<TextView>(R.id.oneos_migration_status)!!.setText(when {
            review -> R.string.oneos_migration_remove_detail
            state.busy -> if (skip) R.string.oneos_migration_saving else R.string.oneos_migration_working
            state.outcome == Outcome.EMPTY -> R.string.oneos_migration_empty
            retry -> if (skip) R.string.oneos_migration_skip_failed else R.string.oneos_migration_failed
            else -> R.string.oneos_migration_intro
        })
        val showOptions = if (state.busy || review) View.GONE else View.VISIBLE
        dialog.findViewById<View>(R.id.oneos_migration_choices)!!.visibility = showOptions
        dialog.findViewById<View>(R.id.oneos_migration_details)!!.visibility = showOptions
        dialog.findViewById<View>(R.id.oneos_migration_skip_info)!!.visibility = showOptions
        dialog.findViewById<View>(R.id.oneos_migration_progress)!!.visibility = if (state.busy) View.VISIBLE else View.GONE
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            isEnabled = !state.busy
            setText(when {
                review -> R.string.oneos_migration_remove
                retry && !skip -> R.string.oneos_migration_retry
                else -> R.string.oneos_migration_continue
            })
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).apply {
            isEnabled = !state.busy
            setText(if (review) R.string.oneos_migration_keep else R.string.oneos_migration_skip)
        }
    }

    /** Android owns the final confirmation. Never invoke a package command through root. */
    @Suppress("DEPRECATION")
    private fun reviewRemoval() {
        if (!model.canRemove()) return finish(R.string.oneos_migration_unavailable)
        val uri = Uri.fromParts("package", OneosLegacyReader.LEGACY, null)
        val pm = requireContext().packageManager
        for (action in listOf(Intent.ACTION_UNINSTALL_PACKAGE, Settings.ACTION_APPLICATION_DETAILS_SETTINGS)) {
            val intent = Intent(action, uri)
            if (action == Intent.ACTION_UNINSTALL_PACKAGE) intent.putExtra(Intent.EXTRA_RETURN_RESULT, true)
            try {
                val handler = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY)
                    ?.activityInfo ?: continue
                uninstall.launch(intent.setClassName(handler.packageName, handler.name))
                return
            } catch (_: RuntimeException) {
                // Some Android builds expose only the app details screen.
            }
        }
        Toast.makeText(requireContext(), R.string.oneos_migration_no_installer, Toast.LENGTH_LONG).show()
    }

    private fun finish(message: Int) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
        dismissAllowingStateLoss()
    }

    companion object {
        private const val TAG = "oneos-migration"

        fun offer(activity: FragmentActivity) {
            val manager = activity.supportFragmentManager
            if (manager.findFragmentByTag(TAG) == null && OneosMigration.offer(activity) != null) {
                OneosMigrationDialog().show(manager, TAG)
            }
        }
    }
}

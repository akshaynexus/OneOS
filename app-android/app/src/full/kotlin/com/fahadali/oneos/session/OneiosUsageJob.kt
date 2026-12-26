package com.fahadali.oneos.session

import android.content.Context
import com.fahadali.oneos.R
import com.fahadali.oneos.core.model.OneiosEngine
import com.fahadali.oneos.core.model.OneiosSystem
import com.fahadali.oneos.core.root.OneiosRoot
import com.fahadali.oneos.core.root.OneiosStatus
import com.fahadali.oneos.core.root.OneiosUsage
import com.fahadali.oneos.core.root.OneiosUsage.Part

/** Also launched from Android's storage page, where the iOS page may never have loaded. */
internal object OneiosUsageJob : BackgroundJob<OneiosUsageJob.State>(State(), "oneos-ios-usage") {
    data class State(
        val busy: Boolean = false,
        val usage: OneiosUsage? = null,
        val status: OneiosStatus? = null,
        val engine: OneiosEngine? = null,
        val message: String? = null,
        val review: OneiosUsage.Selection? = null,
    )

    fun load(ctx: Context, selected: Set<Part> = emptySet(), notice: String? = null) {
        if (state.busy) return
        val app = ctx.applicationContext
        val previous = state
        update(State(busy = true, message = notice))
        executor.execute {
            val result = try {
                val args = if (OneiosJob.automaticProfile) listOf(OneiosSystem.AUTOMATIC_ENGINE) else emptyList()
                val stage = OneiosRootRunner.run(app, OneiosRoot.Verb.STATUS, args, firstLineMs = 20_000L)
                check(stage.ok) { stage.problem }
                val status = OneiosStatus.parse(stage.reply.results)
                check(status.staged) { app.getString(R.string.oneios_usage_no_stage) }
                check(!status.sessionOpen) { app.getString(R.string.oneios_storage_stopped) }
                val engine = OneiosGunyahPrefs.engine(app, status)
                val answer = OneiosRootRunner.run(
                    app, OneiosRoot.Verb.STORAGE, listOf("show") + selected.map { it.id }, limitMs = 5 * 60_000L,
                )
                check(answer.ok) { answer.problem }
                val usage = checkNotNull(OneiosUsage.parse(answer.reply.results)) { app.getString(R.string.oneios_usage_failed) }
                val review = if (selected.isEmpty()) null else {
                    val selection = OneiosUsage.Selection(usage, status, engine, selected)
                    check(previous.status?.let { selection.validFor(it, previous.engine ?: engine) } == true &&
                        selection.validFor(status, engine) &&
                        (Part.IMAGE !in selected || usage.hostedImageKey == previous.usage?.hostedImageKey)) {
                        app.getString(R.string.oneios_usage_changed)
                    }
                    selection
                }
                State(usage = usage, status = status, engine = engine, message = notice, review = review)
            } catch (e: Exception) {
                State(message = listOfNotNull(notice, e.message ?: app.getString(R.string.oneios_usage_failed)).joinToString("\n"))
            }
            update(result)
        }
    }

    /** Cleanup uses the app's exclusive iOS job. Report its result and refresh even outside OneiosActivity. */
    fun delete(ctx: Context, selection: OneiosUsage.Selection) {
        val app = ctx.applicationContext
        if (state.review !== selection || !OneiosJob.canStart() ||
            OneiosGunyahPrefs.engine(app, selection.status) != selection.engine) {
            update(State(message = app.getString(R.string.oneios_usage_changed)))
            return
        }
        OneiosJob.cleanStorage(app, selection)
        update(State(busy = true, message = app.getString(R.string.oneios_usage_running)))
        var unsubscribe: (() -> Unit)? = null
        fun finish(job: OneiosJob.State) {
            if (job.busy || job !== OneiosJob.state) return
            unsubscribe?.invoke()
            update(State())
            load(app, notice = job.message)
        }
        unsubscribe = OneiosJob.observe { if (unsubscribe != null) finish(it) }
        finish(OneiosJob.state)
    }
}

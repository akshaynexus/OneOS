package com.fahadali.oneos.ui

import android.content.Intent
import android.os.Bundle
import com.fahadali.oneos.session.SessionPrefs

/** Also check restored activities and notification intents, which can bypass the catalogue. */
abstract class AndroidRomActivity : ToolbarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // FragmentActivity restores fragments before ToolbarActivity can redirect.
        super.onCreate(savedInstanceState?.takeIf { SessionPrefs.androidRoms(this) })
    }

    final override fun redirect(): Intent? =
        if (SessionPrefs.androidRoms(this)) null else Intent(this, MainActivity::class.java)

    override fun onResume() {
        super.onResume()
        if (!SessionPrefs.androidRoms(this)) finish()
    }
}

/** Full-screen ROM pages set up their own views instead of using ToolbarActivity. */
abstract class AndroidRomScreen : EdgeToEdgeActivity() {
    final override fun onCreate(savedInstanceState: Bundle?) {
        val enabled = SessionPrefs.androidRoms(this)
        super.onCreate(if (enabled) savedInstanceState else null)
        if (!enabled) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        createRomScreen(savedInstanceState)
    }

    protected abstract fun createRomScreen(savedInstanceState: Bundle?)

    override fun onResume() {
        super.onResume()
        if (!SessionPrefs.androidRoms(this)) finish()
    }
}

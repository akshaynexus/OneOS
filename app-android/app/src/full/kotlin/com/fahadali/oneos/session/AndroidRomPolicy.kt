package com.fahadali.oneos.session

import com.fahadali.oneos.core.root.RootScript

/** The OneOS guest script also handles One UI recovery and the manager's own updates.
 * The OneiOS runtime has a separate runner. */
internal object AndroidRomPolicy {
    const val DEFAULT = false

    fun allows(verb: RootScript.Verb, enabled: Boolean): Boolean =
        verb == RootScript.Verb.RECOVER || verb == RootScript.Verb.SELFUPDATE || enabled
}

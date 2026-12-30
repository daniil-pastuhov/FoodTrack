package com.foodtracker.android.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A link into the app (a launcher shortcut, a widget or notification tap) that comes while the
 * add/edit form holds unsaved changes. It waits here while the form asks "Discard changes?": Keep
 * editing drops it, and once the form has gone it goes on. The same rule as iOS's `HeldLink`.
 */
class HeldLink {
    // Whether the open form holds something leaving it would throw away; false with none open.
    private var formHasChanges = false
    private var go by mutableStateOf<(() -> Unit)?>(null)

    /** The form has a link to ask about. */
    val isWaiting: Boolean get() = go != null

    /** Follows a link: [go] runs now, or waits for the form. The latest link wins. */
    fun open(go: () -> Unit) {
        if (formHasChanges) this.go = go else go()
    }

    /** A form comes back with the activity but isn't on screen yet: links wait until it says. */
    fun formRestored() {
        formHasChanges = true
    }

    /** The open form reports what it holds. With nothing to lose, a link that waited goes on. */
    fun formShown(hasChanges: Boolean) {
        formHasChanges = hasChanges
        if (!hasChanges) follow()
    }

    fun keepEditing() {
        go = null
    }

    fun formClosed() {
        formHasChanges = false
        follow()
    }

    private fun follow() {
        val held = go
        go = null
        held?.invoke()
    }
}

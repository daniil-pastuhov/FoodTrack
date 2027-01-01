package com.foodtracker.android.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A link into the app (a launcher shortcut, a widget or notification tap) that comes while a form
 * (an item, an own recipe, a recipe's note) holds unsaved changes. It waits here while the form asks
 * "Discard changes?": Keep editing drops it, and once the form has gone it goes on. The same rule as
 * iOS's `HeldLink`.
 */
class HeldLink {
    /** What asks "Discard changes?" before a link takes it away. */
    enum class Form { Item, OwnRecipe, RecipeNote }

    // The open forms that hold something leaving them would throw away. More than one when a recipe's
    // page with a half-written note has the own recipe editor over it.
    private val unsaved = mutableSetOf<Form>()
    private var go by mutableStateOf<(() -> Unit)?>(null)

    /** The form has a link to ask about. */
    val isWaiting: Boolean get() = go != null

    /** Follows a link: [go] runs now, or waits for the form. The latest link wins. */
    fun open(go: () -> Unit) {
        if (unsaved.isNotEmpty()) this.go = go else go()
    }

    fun hasChanges(form: Form): Boolean = form in unsaved

    /** [form] comes back with the activity but isn't on screen yet: links wait until it says. */
    fun formRestored(form: Form) {
        unsaved += form
    }

    /** The open form reports what it holds. With nothing to lose, a link that waited goes on. */
    fun formShown(form: Form, hasChanges: Boolean) {
        if (hasChanges) unsaved += form else formClosed(form)
    }

    fun keepEditing() {
        go = null
    }

    /** [form] has gone: a link that waited goes on, unless another form still has to ask. */
    fun formClosed(form: Form) {
        unsaved -= form
        if (unsaved.isNotEmpty()) return
        val held = go
        go = null
        held?.invoke()
    }
}

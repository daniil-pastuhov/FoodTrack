package com.foodtracker.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * What the launcher shortcuts open: hands the tap on to [MainActivity] and is gone before anything
 * shows. Android starts a static shortcut's own activity with FLAG_ACTIVITY_CLEAR_TASK, which would
 * throw away the running app and an unsaved form with it; here it clears only this activity's empty
 * task, and the running [MainActivity] gets the shortcut in onNewIntent, as from a widget.
 */
class ShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                .putExtra(MainActivity.EXTRA_SHORTCUT, intent.getStringExtra(MainActivity.EXTRA_SHORTCUT))
        )
        finish()
    }
}

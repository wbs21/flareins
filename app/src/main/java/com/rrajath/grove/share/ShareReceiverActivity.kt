package com.rrajath.grove.share

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Share-sheet target for text and links.
 *
 * Sharing used to route into the removed Capture/Inbox feature. It now creates
 * a normal Markdown note under the notes vault, silently: the activity is
 * `Theme.NoDisplay` and never draws. The write runs on the process scope, so
 * finishing here immediately cannot cancel it.
 */
class ShareReceiverActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as GroveApplication
        val text = intent
            ?.takeIf { it.action == Intent.ACTION_SEND && it.type?.startsWith("text/") == true }
            ?.getStringExtra(Intent.EXTRA_TEXT)
            ?.trim()
            .orEmpty()
        if (text.isNotEmpty()) {
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            app.appScope.launch {
                val saved = runCatching {
                    ShareToNotes.save(
                        app.notesEngine,
                        subject,
                        text,
                        directory = app.notesDirRelative,
                    )
                }.isSuccess
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        app,
                        app.getString(if (saved) R.string.share_saved_to_notes else R.string.share_save_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
        finish()
    }
}

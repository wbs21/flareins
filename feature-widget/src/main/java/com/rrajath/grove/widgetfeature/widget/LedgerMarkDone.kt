package com.rrajath.grove.widgetfeature.widget

import com.rrajath.grove.attachlib.attach.FileRewrite

/**
 * What the host's ledger mark-done port did: the files to reindex with their
 * current text ([reindex], in save order), the reindex [reason], and, when the
 * item was archived to another file, the rewrites attachment following needs.
 * [wrote] is false when the row was out of date: nothing was saved, and its
 * file is reindexed so the widget redraws from the file as it is now.
 */
class LedgerDoneWrite(
    val reindex: List<Pair<String, String>>,
    val reason: String,
    val archived: List<FileRewrite>? = null,
    val wrote: Boolean = true,
)

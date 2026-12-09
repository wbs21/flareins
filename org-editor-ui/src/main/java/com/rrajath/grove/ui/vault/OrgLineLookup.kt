package com.rrajath.grove.orgeditorui.ui.vault

import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline

/**
 * The heading at [lineIndex] in [this] document, or null when the line is not
 * a heading (or the index has drifted). Shared by the editor toolkit (link
 * picker) and the app's read/edit paths; kept in `:org-editor-ui` so the
 * library can resolve a picker trail without depending on `:app`.
 */
fun OrgDocument.headlineAtLine(lineIndex: Int): OrgHeadline? =
    headlines.firstOrNull { it.lineIndex == lineIndex }

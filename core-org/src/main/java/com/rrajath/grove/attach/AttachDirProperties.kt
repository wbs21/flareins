package com.rrajath.grove.coreorg.attach

import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline

/** Case-insensitive property lookup (org property keys are case-insensitive). */
private fun Map<String, String>.prop(key: String): String? =
    entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.takeIf { it.isNotBlank() }

private fun OrgDocument.fileProp(key: String): String? =
    filePropertyDrawer.firstOrNull { it.first.equals(":$key:", ignoreCase = true) }
        ?.second?.takeIf { it.isNotBlank() }

/** The heading's own `:DIR:` (or legacy `:ATTACH_DIR:`); the index stores it for the Vault scope. */
fun OrgHeadline.attachDirProperty(): String? = properties.prop("DIR") ?: properties.prop("ATTACH_DIR")

/** The file-level `:DIR:` (or legacy `:ATTACH_DIR:`); the index stores it for the Vault scope. */
fun OrgDocument.fileAttachDirProperty(): String? = fileProp("DIR") ?: fileProp("ATTACH_DIR")

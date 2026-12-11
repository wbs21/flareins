package com.rrajath.grove.coreorg.attach

/**
 * One indexed owner of an attachment directory: a file-level `:DIR:` property,
 * a heading `:DIR:` property, or a heading id. Produced by the Room index and
 * consumed by the attach scanners, which should not need the database module.
 */
data class IndexedAttachOwner(
    val fileName: String,
    val title: String?,
    val orgId: String?,
    val dirProperty: String? = null,
)

package com.flareins.app.lan

/** Recorded sync event. `source` is a device id or name, never used for decisions. */
data class SyncAuditRecord(
    val id: String,
    val path: String,
    val op: String,
    val source: String,
    val vc: VectorClock? = null,
    val hash: String? = null,
    val detail: String? = null,
    val at: Long = System.currentTimeMillis(),
)

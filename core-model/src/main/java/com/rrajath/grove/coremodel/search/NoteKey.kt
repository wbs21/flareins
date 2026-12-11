package com.rrajath.grove.coremodel.search

/**
 * Stable identity of one indexed note row: the file it lives in plus its
 * heading line. Room's query results use it as a primary-key-shaped value, and
 * UI (the agenda's running-clock badges) uses it as a map key.
 */
data class NoteKey(val fileName: String, val lineIndex: Int)

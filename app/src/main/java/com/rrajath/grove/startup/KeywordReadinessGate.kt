package com.rrajath.grove.startup

import com.rrajath.grove.coreorg.org.OrgKeywords
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Waits until the parser-facing [OrgKeywords] flow has emitted the value that
 * matches the persisted TODO-keyword setting.
 *
 * The flow is seeded with [OrgKeywords.DEFAULT] while DataStore loads, so a
 * consumer that reads it too early indexes every notebook under the wrong
 * keywords. This gate closes that window: [await] only succeeds once the flow
 * value actually equals [OrgKeywords.parse] of the persisted setting.
 *
 * A timeout is *not* permission to proceed. It means bootstrap is not ready, so
 * callers must retry (and keep sync unattached) rather than indexing with the
 * default seed.
 */
internal class KeywordReadinessGate(
    private val keywords: StateFlow<OrgKeywords>,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {

    suspend fun await(todoKeywords: String): OrgKeywords? {
        val expected = OrgKeywords.parse(todoKeywords)
        return withTimeoutOrNull(timeoutMillis) {
            keywords.first { it == expected }
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 5_000L
    }
}

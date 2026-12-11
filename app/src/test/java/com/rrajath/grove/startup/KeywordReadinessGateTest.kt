package com.rrajath.grove.startup

import com.rrajath.grove.coreorg.org.OrgKeywords
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The keyword gate exists because the parser-facing flow is seeded with
 * [OrgKeywords.DEFAULT] while DataStore loads. Indexing under that seed bakes
 * wrong `keyword`/`isDone` values into Room, so a timeout must *not* let the
 * caller proceed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KeywordReadinessGateTest {

    @Test
    fun `returns immediately when the flow already holds the configured value`() = runTest {
        val keywords = MutableStateFlow(OrgKeywords.parse("TODO | DONE"))

        val ready = KeywordReadinessGate(keywords, timeoutMillis = 5_000).await("TODO | DONE")

        assertEquals(OrgKeywords.parse("TODO | DONE"), ready)
    }

    @Test
    fun `waits for the real value after the default seed`() = runTest {
        val keywords = MutableStateFlow(OrgKeywords.DEFAULT)

        val result = async {
            KeywordReadinessGate(keywords, timeoutMillis = 1_000).await("WAITING | FINISHED")
        }
        // Let the gate subscribe before the real value arrives.
        testScheduler.advanceTimeBy(500)
        keywords.value = OrgKeywords.parse("WAITING | FINISHED")

        assertEquals(OrgKeywords.parse("WAITING | FINISHED"), result.await())
    }

    @Test
    fun `times out instead of accepting the default seed`() = runTest {
        val keywords = MutableStateFlow(OrgKeywords.DEFAULT)

        val ready = KeywordReadinessGate(keywords, timeoutMillis = 1_000).await("WAITING | FINISHED")

        assertNull("a timeout must never report readiness", ready)
    }
}

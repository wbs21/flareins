package com.rrajath.grove.ui.newbadge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.rrajath.grove.coreui.ui.newbadge.NEW_FEATURES
import com.rrajath.grove.coreui.ui.newbadge.NewBadgeState
import com.rrajath.grove.coreui.ui.newbadge.NewFeature

class NewBadgeStateTest {

    private val feature = NewFeature(
        id = "f1",
        since = 10300,
        anchors = setOf("a.drawer", "a.row", "a.dest"),
        destination = "a.dest",
    )

    private fun state(baseline: Int?, seen: Set<String> = emptySet()) =
        NewBadgeState.from(baseline, seen, listOf(feature))

    @Test
    fun `no baseline recorded yet shows nothing`() {
        val state = state(baseline = null)
        assertFalse(state.isNew("a.drawer"))
    }

    @Test
    fun `fresh install seeded at the current build shows nothing`() {
        // Onboarding stamps the baseline with the current build, so a feature that
        // shipped in that same build is not "new" to this install.
        val state = state(baseline = 10300)
        assertFalse(state.isNew("a.drawer"))
        assertFalse(state.isNew("a.dest"))
    }

    @Test
    fun `update from an older build badges every anchor`() {
        val state = state(baseline = 10200)
        assertTrue(state.isNew("a.drawer"))
        assertTrue(state.isNew("a.row"))
        assertTrue(state.isNew("a.dest"))
        assertFalse(state.isNew("a.unrelated"))
    }

    @Test
    fun `a seen feature no longer badges`() {
        val state = state(baseline = 10200, seen = setOf("f1"))
        assertFalse(state.isNew("a.drawer"))
    }

    @Test
    fun `only the destination anchor retires the feature`() {
        val state = state(baseline = 10200)
        assertEquals(listOf("f1"), state.featuresReachedAt("a.dest"))
        assertTrue(state.featuresReachedAt("a.drawer").isEmpty())
    }

    @Test
    fun `reset drops the baseline to zero and re-arms the feature`() {
        val state = state(baseline = 0)
        assertTrue(state.isNew("a.dest"))
    }

    @Test
    fun `the shipped registry stays internally consistent`() {
        NEW_FEATURES.forEach { f ->
            assertTrue(
                "${f.id}: destination must be one of its anchors",
                f.destination in f.anchors,
            )
        }
    }
}

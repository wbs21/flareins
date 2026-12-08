package com.rrajath.grove.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingSpecsTest {

    @Test
    fun idsAreUnique() {
        val dupes = SettingSpecs.all.groupBy { it.id }.filterValues { it.size > 1 }.keys
        assertTrue("duplicate spec ids: $dupes", dupes.isEmpty())
    }

    @Test
    fun revealFallbacksPointAtASettingOnTheSamePage() {
        SettingSpecs.all.filter { it.revealFallback != null }.forEach { spec ->
            val fallback = SettingSpecs.byId(spec.revealFallback!!)
            assertTrue("${spec.id} falls back to unknown ${spec.revealFallback}", fallback != null)
            assertEquals("${spec.id} falls back off its page", spec.page, fallback!!.page)
        }
    }

}

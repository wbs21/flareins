package com.rrajath.grove.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchFiltersTest {

    @Test
    fun `adding a tag includes it and clears its exclusion`() {
        val before = SearchFilters(tags = setOf("work"), excludedTags = setOf("urgent"))

        val after = before.withTagAdded("urgent")

        assertEquals(setOf("work", "urgent"), after.tags)
        assertEquals(emptySet<String>(), after.excludedTags)
    }

    @Test
    fun `removing a tag clears both included and excluded filters`() {
        val before = SearchFilters(tags = setOf("work"), excludedTags = setOf("urgent"))

        assertEquals(emptySet<String>(), before.withTagRemoved("work").tags)
        assertEquals(setOf("urgent"), before.withTagRemoved("work").excludedTags)
        assertEquals(emptySet<String>(), before.withTagRemoved("urgent").excludedTags)
        assertEquals(setOf("work"), before.withTagRemoved("urgent").tags)
    }
}

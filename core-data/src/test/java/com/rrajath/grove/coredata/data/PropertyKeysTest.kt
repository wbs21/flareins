package com.rrajath.grove.coredata.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PropertyKeysTest {

    @Test
    fun `join drops append suffixes, blanks and duplicates`() {
        assertEquals("FOO BAR", joinPropertyKeys(listOf("FOO", "FOO+", "", "BAR")))
    }

    @Test
    fun `join returns null when nothing usable remains`() {
        assertNull(joinPropertyKeys(emptyList()))
        assertNull(joinPropertyKeys(listOf("", "+")))
    }

    @Test
    fun `count groups keys case-insensitively and reports the dominant spelling`() {
        val counts = countPropertyKeys(listOf("custom_id FOO", "CUSTOM_ID", "custom_id"))

        assertEquals(mapOf("custom_id" to 3, "FOO" to 1), counts)
    }

    @Test
    fun `count always reports a key even when it appears once`() {
        assertEquals(mapOf("TAG" to 1), countPropertyKeys(listOf("TAG")))
    }

    @Test
    fun `count ignores blank rows and repeated spaces`() {
        assertEquals(mapOf("A" to 1, "B" to 1), countPropertyKeys(listOf("", "A  B")))
    }
}

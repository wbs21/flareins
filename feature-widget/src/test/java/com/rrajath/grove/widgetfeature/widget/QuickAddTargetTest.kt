package com.rrajath.grove.widgetfeature.widget

import com.rrajath.grove.coremodel.settings.GroveSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickAddTargetTest {

    @Test
    fun `unset target uses the task file`() {
        val target = QuickAddTarget.from(GroveSettings())
        assertEquals(QuickAddTarget(GroveSettings.DEFAULT_TODO_FILE, emptyList()), target)
        assertEquals("tasks", target.label)
    }

    @Test
    fun `set target uses its file and heading`() {
        val settings = GroveSettings(
            quickAddTargetFile = "tasks.org",
            quickAddHeadingPath = "Work/Inbox",
        )
        val target = QuickAddTarget.from(settings)
        assertEquals(QuickAddTarget("tasks.org", listOf("Work", "Inbox")), target)
        assertEquals("tasks › Work › Inbox", target.label)
    }

    @Test
    fun `file-level target has no heading path`() {
        val target = QuickAddTarget.from(GroveSettings(quickAddTargetFile = "tasks.org"))
        assertEquals(emptyList<String>(), target.headingPath)
        assertEquals("tasks", target.label)
    }
}

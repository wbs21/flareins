package com.rrajath.grove.accountfeature.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AccountOrgTest {

    private val day = LocalDate.of(2026, 12, 8)
    private val next = day.plusDays(1)

    @Test
    fun `parse and render keep ids tags and amounts`() {
        val text = """
            #+TITLE: Account
            #+TYPE: flareins-account
            #+VERSION: 1

            * 2026-12
            ** [a1b2c3d4] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 12.50
            :NOTE: 豆浆油条
            :END:
            ** [e5f6g7h8] 2026-12-09 :午餐-同事:
            :PROPERTIES:
            :AMOUNT: 8.00
            :END:
        """.trimIndent()

        val records = AccountOrg.parse(text)

        assertEquals(2, records.size)
        assertEquals("a1b2c3d4", records[0].id)
        assertEquals(day, records[0].date)
        assertEquals(1250L, records[0].amountCents)
        assertEquals("早餐", records[0].category)
        assertEquals("豆浆油条", records[0].note)
        assertEquals("午餐-同事", records[1].category)
        assertEquals("", records[1].note)

        val rendered = AccountOrg.render(records)
        assertEquals(
            records.sortedBy { it.id },
            AccountOrg.parse(rendered).sortedBy { it.id },
        )
    }

    @Test
    fun `normalize category removes edges and converts only internal separators`() {
        assertEquals("午餐-同事", AccountOrg.normalizeCategory(" 午餐：同事 "))
        assertEquals("a-b-c", AccountOrg.normalizeCategory("a : b   c"))
        assertEquals("早餐", AccountOrg.normalizeCategory(":早餐:"))
        assertEquals("早餐-午餐", AccountOrg.normalizeCategory("早餐::午餐"))
        assertEquals("早餐-午餐", AccountOrg.normalizeCategory("早餐 ： 午餐"))
        assertEquals("-早餐-", AccountOrg.normalizeCategory(" : -早餐- : "))
        assertEquals("", AccountOrg.normalizeCategory(" :  "))
    }

    @Test
    fun `amounts use cents and two decimals`() {
        assertEquals(314L, AccountOrg.parseAmountToCents("3.14"))
        assertEquals(1200L, AccountOrg.parseAmountToCents("12"))
        assertEquals(1200L, AccountOrg.parseAmountToCents("12.00"))
        assertNull(AccountOrg.parseAmountToCents("0"))
        assertNull(AccountOrg.parseAmountToCents("-1"))
        assertNull(AccountOrg.parseAmountToCents("abc"))
        assertEquals("3.14", AccountOrg.formatAmount(314))
        assertEquals("12.00", AccountOrg.formatAmount(1200))
    }

    @Test
    fun `merge keeps current records by id and adds backup-only records`() {
        val current = """
            * 2026-12
            ** [a1b2c3d4] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 12.50
            :END:
        """.trimIndent()
        val backup = """
            * 2026-12
            ** [a1b2c3d4] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 10.00
            :END:
            ** [e5f6g7h8] 2026-12-09 :交通:
            :PROPERTIES:
            :AMOUNT: 8.00
            :END:
        """.trimIndent()

        val merged = AccountOrg.merge(backup, current)

        assertEquals(2, merged.size)
        assertEquals(1250L, merged.first { it.id == "a1b2c3d4" }.amountCents)
        assertEquals(800L, merged.first { it.id == "e5f6g7h8" }.amountCents)
    }

    @Test
    fun `merge drops an equivalent backup record with a different id`() {
        val current = """
            * 2026-12
            ** [a1b2c3d4] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 12.50
            :NOTE: 豆浆油条
            :END:
        """.trimIndent()
        val backup = """
            * 2026-12
            ** [e5f6g7h8] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 12.50
            :NOTE: 豆浆油条
            :END:
        """.trimIndent()

        val merged = AccountOrg.merge(backup, current)

        assertEquals(1, merged.size)
        assertEquals("a1b2c3d4", merged.single().id)
    }

    @Test
    fun `merge removes duplicate records already present in the current file`() {
        val current = """
            * 2026-12
            ** [a1b2c3d4] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 12.50
            :END:
            ** [a1b2c3d4] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 12.50
            :END:
            ** [e5f6g7h8] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 12.50
            :END:
        """.trimIndent()

        val merged = AccountOrg.merge("", current)

        assertEquals(1, merged.size)
        assertEquals("a1b2c3d4", merged.single().id)
    }

    @Test
    fun `sync merge is commutative and unions records by id`() {
        val a = """
            * 2026-12
            ** [a1b2c3d4] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 12.50
            :END:
        """.trimIndent()
        val b = """
            * 2026-12
            ** [e5f6g7h8] 2026-12-09 :交通:
            :PROPERTIES:
            :AMOUNT: 8.00
            :END:
        """.trimIndent()

        val ab = AccountOrg.mergeForSync(a, b).sortedBy { it.id }
        val ba = AccountOrg.mergeForSync(b, a).sortedBy { it.id }

        assertEquals(ab, ba)
        assertEquals(listOf("a1b2c3d4", "e5f6g7h8"), ab.map { it.id })
        assertEquals(AccountOrg.render(AccountOrg.mergeForSync(a, b)), AccountOrg.mergeForSyncText(b, a))
    }

    @Test
    fun `sync merge picks a deterministic record for a conflicting id`() {
        val a = """
            * 2026-12
            ** [a1b2c3d4] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 12.50
            :END:
        """.trimIndent()
        val b = """
            * 2026-12
            ** [a1b2c3d4] 2026-12-08 :早餐:
            :PROPERTIES:
            :AMOUNT: 10.00
            :END:
        """.trimIndent()

        val ab = AccountOrg.mergeForSync(a, b).single()
        val ba = AccountOrg.mergeForSync(b, a).single()

        assertEquals(ab, ba)
        assertTrue(ab.amountCents == 1250L || ab.amountCents == 1000L)
    }

    @Test
    fun `sync merge collapses equivalent records to the smaller id`() {
        val a = "* 2026-12\n** [a1b2c3d4] 2026-12-08 :早餐:\n:PROPERTIES:\n:AMOUNT: 12.50\n:END:\n"
        val b = "* 2026-12\n** [e5f6g7h8] 2026-12-08 :早餐:\n:PROPERTIES:\n:AMOUNT: 12.50\n:END:\n"

        val merged = AccountOrg.mergeForSync(a, b)

        assertEquals(1, merged.size)
        assertEquals("a1b2c3d4", merged.single().id)
        assertEquals(merged, AccountOrg.mergeForSync(b, a))
    }

    @Test
    fun `sync merge removes a baselined record deleted on the other side`() {
        val base = "* 2026-12\n** [a1b2c3d4] 2026-12-08 :早餐:\n:PROPERTIES:\n:AMOUNT: 12.50\n:END:\n"
        val local = ""
        val remote = base

        val merged = AccountOrg.mergeForSync(base, local, remote)

        assertTrue(merged.isEmpty())
    }

    @Test
    fun `sync merge keeps a modified record when the other side deleted it`() {
        val base = "* 2026-12\n** [a1b2c3d4] 2026-12-08 :早餐:\n:PROPERTIES:\n:AMOUNT: 12.50\n:END:\n"
        val local = "* 2026-12\n** [a1b2c3d4] 2026-12-08 :早餐:\n:PROPERTIES:\n:AMOUNT: 15.00\n:END:\n"
        val remote = "* 2026-12\n** [e5f6g7h8] 2026-12-09 :交通:\n:PROPERTIES:\n:AMOUNT: 8.00\n:END:\n"

        val merged = AccountOrg.mergeForSync(base, local, remote)

        assertEquals(2, merged.size)
        assertEquals(1500L, merged.first { it.id == "a1b2c3d4" }.amountCents)
        assertEquals(800L, merged.first { it.id == "e5f6g7h8" }.amountCents)
    }

    @Test
    fun `sync merge filters ids recorded in the tombstone journal`() {
        val text = "* 2026-12\n** [a1b2c3d4] 2026-12-08 :早餐:\n:PROPERTIES:\n:AMOUNT: 12.50\n:END:\n"

        val merged = AccountOrg.mergeForSync(null, text, text, setOf("a1b2c3d4"))

        assertTrue(merged.isEmpty())
    }
}

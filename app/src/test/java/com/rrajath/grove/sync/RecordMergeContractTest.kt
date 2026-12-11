package com.rrajath.grove.sync

import com.flareins.record.AccountOrg
import com.flareins.record.CheckinOrg
import com.rrajath.grove.coreorg.org.CanonicalContent
import com.rrajath.grove.coreorg.org.TaskRecordMerge
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.rrajath.grove.testing.TestGroveApplication
import java.io.File

/** Shared behavior contract with the Obsidian plugin. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class RecordMergeContractTest {

    private val vectors = JSONObject(File("../contract/record-merge-vectors.json").readText())

    @Test
    fun canonicalHashMatchesPluginContract() {
        vectors.getJSONArray("canonical").forEachObject { item ->
            assertEquals(
                item.getString("name"),
                item.getString("sha256"),
                CanonicalContent.sha256(item.getString("input")),
            )
        }
    }

    @Test
    fun taskMergeMatchesPluginContract() {
        vectors.getJSONArray("tasks").forEachObject { item ->
            val result = TaskRecordMerge.mergeForSync(
                baseText = item.optNullableString("base"),
                aText = item.getString("a"),
                bText = item.getString("b"),
                deletedIds = item.optStringSet("deletedIds"),
            ).text
            assertEquals(item.getString("name"), item.getString("expected"), result)
        }
    }

    @Test
    fun checkinMergeMatchesPluginContract() {
        vectors.getJSONArray("checkins").forEachObject { item ->
            assertEquals(
                item.getString("name"),
                item.getString("expected"),
                CheckinOrg.mergeForSync(item.getString("a"), item.getString("b")),
            )
        }
    }

    @Test
    fun accountMergeMatchesPluginContract() {
        vectors.getJSONArray("account").forEachObject { item ->
            assertEquals(
                item.getString("name"),
                item.getString("expected"),
                AccountOrg.mergeForSyncText(
                    baseText = item.optNullableString("base"),
                    aText = item.getString("a"),
                    bText = item.getString("b"),
                    deletedIds = item.optStringSet("deletedIds"),
                ),
            )
        }
    }

    private inline fun JSONArray.forEachObject(block: (JSONObject) -> Unit) {
        for (index in 0 until length()) block(getJSONObject(index))
    }

    private fun JSONObject.optNullableString(name: String): String? =
        if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }

    private fun JSONObject.optStringSet(name: String): Set<String> {
        val array = optJSONArray(name) ?: return emptySet()
        return buildSet {
            for (index in 0 until array.length()) {
                array.optString(index).takeIf { it.isNotEmpty() }?.let(::add)
            }
        }
    }
}

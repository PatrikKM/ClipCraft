package com.clipcraft.editor.data

import com.clipcraft.editor.domain.model.EditorMode
import org.junit.Assert.assertEquals
import org.junit.Test

private class MapStorage : KeyValueStorage {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        map[key] = value
    }
}

class RecentExportsRepositoryTest {

    private fun item(i: Int) = RecentExport(
        id = "id_$i",
        uri = "content://media/$i",
        displayName = "clip_$i.mp4",
        mimeType = "video/mp4",
        mode = EditorMode.VIDEO,
        durationMs = 5_000L,
        sizeBytes = 1024L * 1024L,
        createdAtEpochMs = i.toLong() * 1000L
    )

    @Test
    fun keeps_newest_first_and_caps_at_30_items() {
        val repo = RecentExportsRepository(MapStorage()) { true }
        for (i in 1..35) {
            repo.add(item(i))
        }

        val loaded = repo.loadVerified()
        assertEquals(30, loaded.size)
        assertEquals("id_35", loaded.first().id)
        assertEquals("id_6", loaded.last().id)
    }

    @Test
    fun prunes_externally_deleted_uris() {
        val storage = MapStorage()
        val existing = mutableSetOf("content://media/1", "content://media/2")
        val repo = RecentExportsRepository(storage) { it in existing }

        repo.add(item(1))
        repo.add(item(2))
        existing.remove("content://media/1")

        val verified = repo.loadVerified()
        assertEquals(listOf("id_2"), verified.map { it.id })

        // Verify pruned list was persisted
        val reloaded = RecentExportsRepository(storage) { true }.loadVerified()
        assertEquals(listOf("id_2"), reloaded.map { it.id })
    }

    @Test
    fun remove_missing_id_keeps_existing_items_intact() {
        val repo = RecentExportsRepository(MapStorage()) { true }
        repo.add(item(1))
        repo.add(item(2))
        repo.remove("does_not_exist")
        assertEquals(listOf("id_2", "id_1"), repo.exports.value.map { it.id })
    }
}

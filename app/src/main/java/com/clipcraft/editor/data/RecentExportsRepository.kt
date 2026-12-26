package com.clipcraft.editor.data

import android.content.Context
import android.net.Uri
import com.clipcraft.editor.domain.model.EditorMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.FileNotFoundException

@Serializable
data class RecentExport(
    val id: String,
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val mode: EditorMode,
    val durationMs: Long,
    val sizeBytes: Long,
    val createdAtEpochMs: Long
)

class RecentExportsRepository(
    private val storage: KeyValueStorage,
    private val uriExists: (String) -> Boolean
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _exports = MutableStateFlow(readRaw().sortedByDescending { it.createdAtEpochMs }.take(MAX_ITEMS))
    val exports: StateFlow<List<RecentExport>> = _exports.asStateFlow()

    fun loadVerified(): List<RecentExport> {
        // Snapshot under lock so Binder IPC checks don't block concurrent add() calls
        val snapshot = synchronized(this) { readRaw() }
        val missingIds = snapshot
            .filterNot { uriExists(it.uri) }
            .mapTo(mutableSetOf()) { it.id }

        return synchronized(this) {
            val current = readRaw()
            val verified = current
                .filterNot { it.id in missingIds }
                .sortedByDescending { it.createdAtEpochMs }
                .take(MAX_ITEMS)
            if (missingIds.isNotEmpty() || verified != current) {
                writeRaw(verified)
            }
            _exports.value = verified
            verified
        }
    }

    @Synchronized
    fun add(entry: RecentExport) {
        val current = readRaw().filterNot { it.id == entry.id || it.uri == entry.uri }
        val updated = (listOf(entry) + current)
            .sortedByDescending { it.createdAtEpochMs }
            .take(MAX_ITEMS)
        writeRaw(updated)
        _exports.value = updated
    }

    @Synchronized
    fun remove(id: String) {
        val raw = readRaw()
        val updated = raw.filterNot { it.id == id }
        if (updated.size != raw.size) {
            writeRaw(updated)
            _exports.value = updated
        }
    }

    private fun readRaw(): List<RecentExport> {
        val serialized = storage.getString(KEY_RECENT_EXPORTS) ?: return emptyList()
        return runCatching { json.decodeFromString<List<RecentExport>>(serialized) }
            .getOrDefault(emptyList())
    }

    private fun writeRaw(list: List<RecentExport>) {
        storage.putString(KEY_RECENT_EXPORTS, json.encodeToString(list))
    }

    companion object {
        const val MAX_ITEMS = 30
        private const val KEY_RECENT_EXPORTS = "recent_exports_json"

        fun create(context: Context): RecentExportsRepository {
            val resolver = context.contentResolver
            return RecentExportsRepository(
                storage = SharedPrefsKeyValueStorage(context, "clipcraft_exports"),
                uriExists = { uriStr ->
                    try {
                        resolver.openAssetFileDescriptor(Uri.parse(uriStr), "r")?.use { true } ?: false
                    } catch (_: FileNotFoundException) {
                        false
                    } catch (_: IllegalArgumentException) {
                        false
                    } catch (_: SecurityException) {
                        // Do not permanently wipe entries on transient permission/restore errors
                        true
                    } catch (_: Throwable) {
                        true
                    }
                }
            )
        }
    }
}

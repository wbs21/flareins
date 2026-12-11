package com.flareins.app.data

import android.content.Context
import com.flareins.app.lan.LanSyncMeta
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * FlareIns' full-vault sync settings. Deliberately separate from Bloom's
 * task/DataStore settings: the sync subsystem can only see the notes vault and
 * the pairing state, never the task library.
 */
class NotesSyncSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("flareins_notes_sync", Context.MODE_PRIVATE)
    private val clientIdLock = Any()

    var syncCode: String
        get() = prefs.getString(KEY_SYNC_CODE, "") ?: ""
        set(value) {
            prefs.edit()
                .putString(KEY_SYNC_CODE, value)
                .putLong(KEY_SYNC_CODE_SET_AT, if (value.isBlank()) 0L else System.currentTimeMillis())
                .apply()
        }

    val syncCodeSetAt: Long get() = prefs.getLong(KEY_SYNC_CODE_SET_AT, 0L)

    fun isSyncCodeExpired(): Boolean {
        val setAt = syncCodeSetAt
        return setAt > 0L && System.currentTimeMillis() - setAt > SYNC_CODE_TTL_MS
    }

    var lastSyncGcAt: Long
        get() = prefs.getLong(KEY_LAST_SYNC_GC_AT, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_SYNC_GC_AT, value).apply() }

    var blockedDevices: Set<String>
        get() = prefs.getStringSet(KEY_BLOCKED_DEVICES, emptySet())?.toSet() ?: emptySet()
        set(value) { prefs.edit().putStringSet(KEY_BLOCKED_DEVICES, value).apply() }

    /** Devices whose first full-vault sync the user has explicitly confirmed. */
    var confirmedInitialSyncPeers: Set<String>
        get() = prefs.getStringSet(KEY_CONFIRMED_INITIAL_SYNC, emptySet())?.toSet() ?: emptySet()
        set(value) { prefs.edit().putStringSet(KEY_CONFIRMED_INITIAL_SYNC, value).apply() }

    fun isInitialSyncConfirmed(peerName: String): Boolean =
        confirmedInitialSyncPeers.any { it.equals(peerName, ignoreCase = true) }

    fun confirmInitialSync(peerName: String) {
        confirmedInitialSyncPeers = confirmedInitialSyncPeers
            .filterNot { it.equals(peerName, ignoreCase = true) }
            .toSet() + peerName
    }

    var lastLanPeerName: String
        get() = prefs.getString(KEY_PEER_NAME, "") ?: ""
        set(value) { prefs.edit().putString(KEY_PEER_NAME, value).apply() }

    var lastLanPeerHost: String
        get() = prefs.getString(KEY_PEER_HOST, "") ?: ""
        set(value) { prefs.edit().putString(KEY_PEER_HOST, value).apply() }

    var lastLanPeerPort: Int
        get() = prefs.getInt(KEY_PEER_PORT, 0)
        set(value) { prefs.edit().putInt(KEY_PEER_PORT, value).apply() }

    var lanAutoSyncEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SYNC, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_SYNC, value).apply() }

    var lanFirstConnectStartedAt: Long
        get() = prefs.getLong(KEY_FIRST_CONNECT_STARTED, 0)
        set(value) { prefs.edit().putLong(KEY_FIRST_CONNECT_STARTED, value).apply() }

    var lanFirstConnectDurationMs: Long
        get() = prefs.getLong(KEY_FIRST_CONNECT_DURATION, 0)
        set(value) { prefs.edit().putLong(KEY_FIRST_CONNECT_DURATION, value).apply() }

    var historySyncEnabled: Boolean
        get() = prefs.getBoolean(KEY_HISTORY_SYNC, false)
        set(value) { prefs.edit().putBoolean(KEY_HISTORY_SYNC, value).apply() }

    var lanHistoryCursor: Int
        get() = prefs.getInt(KEY_HISTORY_CURSOR, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(KEY_HISTORY_CURSOR, value).apply() }

    var syncAttachmentsEnabled: Boolean
        get() = prefs.getBoolean(KEY_SYNC_ATTACHMENTS, true)
        set(value) { prefs.edit().putBoolean(KEY_SYNC_ATTACHMENTS, value).apply() }

    var lanBackgroundSyncEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKGROUND_SYNC, false)
        set(value) { prefs.edit().putBoolean(KEY_BACKGROUND_SYNC, value).apply() }

    var lanSyncMeta: LanSyncMeta
        get() = LanSyncMeta.from(prefs.getString(KEY_LAN_SYNC_META, null))
        set(value) { prefs.edit().putString(KEY_LAN_SYNC_META, value.toJson().toString()).apply() }

    var lanDeviceSyncAt: Map<String, Long>
        get() = runCatching {
            JSONArray(prefs.getString(KEY_LAN_DEVICE_SYNC_AT, "[]") ?: "[]").let { array ->
                buildMap {
                    for (index in 0 until array.length()) {
                        val entry = array.optJSONObject(index) ?: continue
                        put(entry.optString("device"), entry.optLong("at"))
                    }
                }
            }
        }.getOrDefault(emptyMap())
        set(value) {
            val array = JSONArray()
            value.toSortedMap().forEach { (device, at) ->
                array.put(JSONObject().put("device", device).put("at", at))
            }
            prefs.edit().putString(KEY_LAN_DEVICE_SYNC_AT, array.toString()).apply()
        }

    fun forgetDeviceSyncMeta(name: String) {
        lanDeviceSyncAt = lanDeviceSyncAt.filterKeys { !it.equals(name, ignoreCase = true) }
        val meta = lanSyncMeta
        if (meta.device.equals(name, ignoreCase = true)) {
            lanSyncMeta = meta.copy(device = null, summary = null, clock = emptyMap())
        }
    }

    /**
     * Permanent pairing keys indexed by desktop device name; one per paired
     * desktop. Kept in this separate store so vault sync never touches Bloom's
     * settings DataStore.
     */
    var lanPermanentKeys: Map<String, String>
        get() {
            val result = mutableMapOf<String, String>()
            runCatching {
                val json = JSONObject(prefs.getString(KEY_PERMANENT_KEYS, null) ?: "{}")
                json.keys().forEach { name ->
                    json.optString(name).takeIf { it.isNotBlank() }?.let { result[name] = it }
                }
            }
            return result
        }
        set(value) {
            val json = JSONObject()
            value.toSortedMap().forEach { (name, key) -> json.put(name, key) }
            prefs.edit().putString(KEY_PERMANENT_KEYS, json.toString()).apply()
        }

    fun permanentKeyFor(deviceName: String): String? =
        lanPermanentKeys[deviceName]?.takeIf { it.isNotBlank() }

    fun rememberPermanentKey(deviceName: String, key: String) {
        lanPermanentKeys = lanPermanentKeys + (deviceName to key)
    }

    val hasPairedKey: Boolean
        get() = lanPermanentKeys.values.any { it.isNotBlank() }

    fun forgetOneDevice(name: String) {
        val remaining = lanPermanentKeys.filterKeys { !it.equals(name, ignoreCase = true) }
        lanPermanentKeys = remaining
        if (lastLanPeerName.equals(name, ignoreCase = true)) {
            lastLanPeerName = ""
            lastLanPeerHost = ""
            lastLanPeerPort = 0
        }
        if (remaining.isEmpty() && syncCode.isBlank()) autoConnectEnabled = false
        forgetDeviceSyncMeta(name)
    }

    /** Intent to reconnect automatically on foreground / network restore. */
    var autoConnectEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CONNECT, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_CONNECT, value).apply() }

    val lanClientId: String
        get() = synchronized(clientIdLock) {
            val existing = prefs.getString(KEY_CLIENT_ID, "") ?: ""
            if (existing.isNotEmpty()) {
                existing
            } else {
                val generated = UUID.randomUUID().toString()
                prefs.edit().putString(KEY_CLIENT_ID, generated).apply()
                generated
            }
        }

    companion object {
        const val SYNC_CODE_TTL_MS: Long = 2 * 60 * 60 * 1000L
        private const val KEY_SYNC_CODE = "syncCode"
        private const val KEY_SYNC_CODE_SET_AT = "syncCodeSetAt"
        private const val KEY_LAST_SYNC_GC_AT = "lastSyncGcAt"
        private const val KEY_BLOCKED_DEVICES = "blockedDevices"
        private const val KEY_CONFIRMED_INITIAL_SYNC = "confirmedInitialSyncPeers"
        private const val KEY_PEER_NAME = "peerName"
        private const val KEY_PEER_HOST = "peerHost"
        private const val KEY_PEER_PORT = "peerPort"
        private const val KEY_AUTO_SYNC = "autoSync"
        private const val KEY_FIRST_CONNECT_STARTED = "firstConnectStarted"
        private const val KEY_FIRST_CONNECT_DURATION = "firstConnectDuration"
        private const val KEY_HISTORY_SYNC = "historySync"
        private const val KEY_HISTORY_CURSOR = "historyCursor"
        private const val KEY_SYNC_ATTACHMENTS = "syncAttachments"
        private const val KEY_BACKGROUND_SYNC = "backgroundSync"
        private const val KEY_LAN_SYNC_META = "lanSyncMeta"
        private const val KEY_LAN_DEVICE_SYNC_AT = "lanDeviceSyncAt"
        private const val KEY_PERMANENT_KEYS = "permanentKeys"
        private const val KEY_AUTO_CONNECT = "autoConnect"
        private const val KEY_CLIENT_ID = "clientId"
    }
}

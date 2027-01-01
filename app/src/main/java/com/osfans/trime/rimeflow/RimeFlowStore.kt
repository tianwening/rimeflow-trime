/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.json.JSONObject

data class RimeFlowClipboardSource(
    val deviceId: String,
    val displayName: String,
)

object RimeFlowStore {
    private const val PREFS_NAME = "rimeflow_sync"
    private const val SECRET_PREFS_NAME = "rimeflow_sync_secrets"
    private const val KEY_CLIENT_STATE = "client_state_json"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_AUTO_WRITE = "auto_write"
    private const val KEY_SYNC_CLIPBOARD = "sync_clipboard"
    private const val KEY_IDENTITY = "identity_json"
    private const val KEY_TOKEN = "token"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_GROUP_ID = "group_id"
    private const val KEY_LAST_CURSOR = "last_cursor"
    private const val KEY_PEERS = "peers_json"
    private const val KEY_INVITE_ID = "last_invite_id"
    private const val KEY_JOIN_REQUEST_ID = "join_request_id"
    private const val KEY_JOIN_SECRET = "join_secret"
    private const val KEY_JOIN_INVITE_ID = "join_invite_id"
    private const val KEY_JOIN_INVITE_PAYLOAD = "join_invite_payload"
    private const val KEY_JOIN_ATTEMPT = "join_attempt_json"
    private const val KEY_CLIPBOARD_SOURCES = "clipboard_sources_json"
    private const val MAX_CLIPBOARD_SOURCES = 200

    private val SENSITIVE_KEYS =
        listOf(
            KEY_CLIENT_STATE,
            KEY_IDENTITY,
            KEY_TOKEN,
            KEY_JOIN_SECRET,
            KEY_JOIN_INVITE_PAYLOAD,
            KEY_JOIN_ATTEMPT,
        )

    private lateinit var prefs: SharedPreferences
    private lateinit var secretPrefs: SharedPreferences
    private lateinit var secretCipher: RimeFlowSecretCipher
    private val clipboardSourcesLock = Any()

    lateinit var appContext: Context
        private set

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        if (::prefs.isInitialized && ::secretPrefs.isInitialized && ::secretCipher.isInitialized) {
            return
        }
        prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        secretPrefs = appContext.getSharedPreferences(SECRET_PREFS_NAME, Context.MODE_PRIVATE)
        secretCipher = AndroidKeystoreSecretCipherFactory.create(appContext, secretPrefs)
        migrateLegacySecretsLocked()
    }

    @Synchronized
    internal fun initForTest(
        plainPrefs: SharedPreferences,
        encryptedPrefs: SharedPreferences,
        cipher: RimeFlowSecretCipher,
    ) {
        prefs = plainPrefs
        secretPrefs = encryptedPrefs
        secretCipher = cipher
        migrateLegacySecretsLocked()
    }

    private fun p(): SharedPreferences {
        check(::prefs.isInitialized) { "RimeFlowStore is not initialized" }
        return prefs
    }

    private fun sp(): SharedPreferences {
        check(::secretPrefs.isInitialized) { "RimeFlowStore is not initialized" }
        return secretPrefs
    }

    private fun cipher(): RimeFlowSecretCipher {
        check(::secretCipher.isInitialized) { "RimeFlowStore is not initialized" }
        return secretCipher
    }

    private fun migrateLegacySecretsLocked() {
        val legacyKeysPresent = SENSITIVE_KEYS.filter { prefs.contains(it) }
        if (legacyKeysPresent.isEmpty()) {
            return
        }
        val secretEditor = secretPrefs.edit()
        var wroteSecret = false
        for (key in legacyKeysPresent) {
            val legacyValue = prefs.getString(key, "") ?: ""
            if (legacyValue.isNotEmpty() && !secretPrefs.contains(key)) {
                secretEditor.putString(key, secretCipher.encrypt(key, legacyValue))
                wroteSecret = true
            }
        }
        if (!wroteSecret || secretEditor.commit()) {
            val plainEditor = prefs.edit()
            for (key in legacyKeysPresent) {
                plainEditor.remove(key)
            }
            plainEditor.apply()
        }
    }

    private fun getSecretString(key: String): String {
        val stored = sp().getString(key, "") ?: ""
        if (stored.isEmpty()) {
            return ""
        }
        return cipher().decrypt(key, stored) ?: ""
    }

    private fun putSecretString(
        key: String,
        value: String,
    ) {
        val editor = sp().edit()
        if (value.isEmpty()) {
            editor.remove(key)
        } else {
            editor.putString(key, cipher().encrypt(key, value))
        }
        editor.apply()
    }

    var serverUrl: String
        get() = p().getString(KEY_SERVER_URL, "http://10.0.2.2:8787")!!.trimEnd('/')
        set(value) = p().edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply()

    var enabled: Boolean
        get() = p().getBoolean(KEY_ENABLED, false)
        set(value) = p().edit().putBoolean(KEY_ENABLED, value).apply()

    var autoWrite: Boolean
        get() = p().getBoolean(KEY_AUTO_WRITE, false)
        set(value) = p().edit().putBoolean(KEY_AUTO_WRITE, value).apply()

    var syncClipboard: Boolean
        get() = p().getBoolean(KEY_SYNC_CLIPBOARD, false)
        set(value) = p().edit().putBoolean(KEY_SYNC_CLIPBOARD, value).apply()

    var identityJson: String
        get() = getSecretString(KEY_IDENTITY)
        set(value) = putSecretString(KEY_IDENTITY, value)

    var token: String
        get() = getSecretString(KEY_TOKEN)
        set(value) = putSecretString(KEY_TOKEN, value)

    var deviceId: String
        get() = p().getString(KEY_DEVICE_ID, "")!!
        set(value) = p().edit().putString(KEY_DEVICE_ID, value).apply()

    var deviceName: String
        get() = p().getString(KEY_DEVICE_NAME, "Android 设备")!!
        set(value) = p().edit().putString(KEY_DEVICE_NAME, value).apply()

    var groupId: String
        get() = p().getString(KEY_GROUP_ID, "")!!
        set(value) = p().edit().putString(KEY_GROUP_ID, value).apply()

    var lastCursor: Long
        get() = p().getLong(KEY_LAST_CURSOR, 0L)
        set(value) = p().edit().putLong(KEY_LAST_CURSOR, value).apply()

    var peersJson: String
        get() = p().getString(KEY_PEERS, "[]")!!
        set(value) = p().edit().putString(KEY_PEERS, value).apply()

    var lastInviteId: String
        get() = p().getString(KEY_INVITE_ID, "")!!
        set(value) = p().edit().putString(KEY_INVITE_ID, value).apply()

    var joinRequestId: String
        get() = p().getString(KEY_JOIN_REQUEST_ID, "")!!
        set(value) = p().edit().putString(KEY_JOIN_REQUEST_ID, value).apply()

    var joinSecret: String
        get() = getSecretString(KEY_JOIN_SECRET)
        set(value) = putSecretString(KEY_JOIN_SECRET, value)

    var joinInviteId: String
        get() = p().getString(KEY_JOIN_INVITE_ID, "")!!
        set(value) = p().edit().putString(KEY_JOIN_INVITE_ID, value).apply()

    var joinInvitePayload: String
        get() = getSecretString(KEY_JOIN_INVITE_PAYLOAD)
        set(value) = putSecretString(KEY_JOIN_INVITE_PAYLOAD, value)

    private fun lookupPeerDisplayName(deviceId: String): String {
        val normalizedId = deviceId.trim()
        if (normalizedId.isEmpty()) {
            return ""
        }
        val peersElement =
            try {
                Json.parseToJsonElement(peersJson)
            } catch (_: Exception) {
                return ""
            }
        val peers = peersElement as? JsonArray ?: return ""
        for (item in peers) {
            val peer = item as? JsonObject ?: continue
            val id = peer["device_id"]?.jsonPrimitive?.contentOrNull?.trim() ?: continue
            if (id == normalizedId) {
                return peer["display_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            }
        }
        return ""
    }

    fun resolvePeerDisplayName(
        deviceId: String,
        fallbackName: String = "",
    ): String {
        val normalizedId = deviceId.trim()
        val trimmedFallback = fallbackName.trim()
        val peerName = lookupPeerDisplayName(normalizedId)
        return when {
            peerName.isNotEmpty() && peerName != normalizedId -> peerName
            trimmedFallback.isNotEmpty() && trimmedFallback != normalizedId -> trimmedFallback
            trimmedFallback.isNotEmpty() -> trimmedFallback
            else -> normalizedId
        }
    }

    private fun readClipboardSourcesLocked(): MutableMap<String, JsonObject> {
        val raw = p().getString(KEY_CLIPBOARD_SOURCES, "{}") ?: "{}"
        val parsed =
            try {
                Json.parseToJsonElement(raw).jsonObject
            } catch (_: Exception) {
                return LinkedHashMap()
            }
        val result = LinkedHashMap<String, JsonObject>(parsed.size)
        for ((key, value) in parsed) {
            val obj = value as? JsonObject ?: continue
            result[key] = obj
        }
        return result
    }

    private fun writeClipboardSourcesLocked(entries: Map<String, JsonObject>) {
        val json =
            buildJsonObject {
                for ((key, value) in entries) {
                    put(key, value)
                }
            }
        p().edit().putString(KEY_CLIPBOARD_SOURCES, json.toString()).apply()
    }

    fun recordClipboardSource(
        beanId: Int,
        deviceId: String,
        displayName: String = "",
        recordedAtUnixMs: Long = System.currentTimeMillis(),
    ) {
        if (beanId <= 0) {
            return
        }
        val normalizedId = deviceId.trim()
        val resolvedName = resolvePeerDisplayName(normalizedId, displayName)
        if (normalizedId.isEmpty() && resolvedName.isEmpty()) {
            return
        }
        synchronized(clipboardSourcesLock) {
            val entries = readClipboardSourcesLocked()
            entries[beanId.toString()] =
                buildJsonObject {
                    put("device_id", normalizedId)
                    put("display_name", resolvedName)
                    put("recorded_at", recordedAtUnixMs)
                }
            if (entries.size > MAX_CLIPBOARD_SOURCES) {
                val toRemove =
                    entries.entries
                        .sortedBy { it.value["recorded_at"]?.jsonPrimitive?.longOrNull ?: 0L }
                        .take(entries.size - MAX_CLIPBOARD_SOURCES)
                        .map { it.key }
                for (key in toRemove) {
                    entries.remove(key)
                }
            }
            writeClipboardSourcesLocked(entries)
        }
    }

    fun getClipboardSource(beanId: Int): RimeFlowClipboardSource? {
        if (beanId <= 0) {
            return null
        }
        val entry =
            synchronized(clipboardSourcesLock) {
                readClipboardSourcesLocked()[beanId.toString()]
            } ?: return null
        val deviceId = entry["device_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val storedName = entry["display_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val resolvedName = resolvePeerDisplayName(deviceId, storedName)
        if (deviceId.isEmpty() && resolvedName.isEmpty()) {
            return null
        }
        return RimeFlowClipboardSource(
            deviceId = deviceId,
            displayName = resolvedName,
        )
    }

    fun getClipboardSourceDisplay(beanId: Int): String? {
        val source = getClipboardSource(beanId) ?: return null
        return source.displayName.ifBlank { source.deviceId }.ifBlank { null }
    }

    fun removeClipboardSource(beanId: Int) {
        if (beanId <= 0) {
            return
        }
        synchronized(clipboardSourcesLock) {
            val entries = readClipboardSourcesLocked()
            if (entries.remove(beanId.toString()) != null) {
                writeClipboardSourcesLocked(entries)
            }
        }
    }

    fun clearClipboardSources() {
        synchronized(clipboardSourcesLock) {
            p().edit().remove(KEY_CLIPBOARD_SOURCES).apply()
        }
    }

    fun clearJoinState() {
        p().edit()
            .putString(KEY_JOIN_REQUEST_ID, "")
            .putString(KEY_JOIN_INVITE_ID, "")
            .apply()
        sp().edit()
            .remove(KEY_JOIN_SECRET)
            .remove(KEY_JOIN_INVITE_PAYLOAD)
            .remove(KEY_JOIN_ATTEMPT)
            .apply()
    }

    var joinAttemptJson: String
        get() {
            val stored = getSecretString(KEY_JOIN_ATTEMPT)
            if (stored.isNotBlank()) {
                return stored
            }
            val requestId = joinRequestId
            val secret = joinSecret
            val inviteId = joinInviteId
            val invitePayload = joinInvitePayload
            if (requestId.isEmpty() || secret.isEmpty()) {
                return ""
            }
            return JSONObject()
                .put("invite_id", inviteId)
                .put("invite_payload", invitePayload)
                .put("request_id", requestId)
                .put("request_secret", secret)
                .put("expires_at", 0L)
                .toString()
        }
        set(value) = putSecretString(KEY_JOIN_ATTEMPT, value)

    /**
     * Loads the persisted [ClientState] JSON. Older installs only stored the
     * individual legacy keys; they are folded into a state object on first run
     * so existing pairings survive the upgrade.
     */
    fun loadClientStateJson(): String {
        val stored = getSecretString(KEY_CLIENT_STATE)
        if (stored.isNotBlank()) {
            return stored
        }
        val state = JSONObject()
        state.put("server_url", serverUrl)
        state.put("token", token)
        state.put("group_id", groupId)
        state.put("cursor", lastCursor)
        state.put("sync_clipboard", syncClipboard)
        state.put("auto_write", autoWrite)
        val identity = identityJson
        if (identity.isNotBlank()) {
            try {
                state.put("identity", JSONObject(identity))
            } catch (_: Exception) {
                // Ignore malformed legacy identity; it will be regenerated on pairing.
            }
        }
        val peers = peersJson
        if (peers.isNotBlank()) {
            try {
                state.put("peers", JSONArray(peers))
            } catch (_: Exception) {
                // Ignore malformed legacy peers; the next refresh replaces them.
            }
        }
        return state.toString()
    }

    /**
     * Persists a [ClientState] snapshot exported by the Rust core and mirrors
     * the derived fields legacy UI code reads into individual prefs keys.
     */
    fun saveClientState(stateJson: String) {
        val state = try {
            JSONObject(stateJson)
        } catch (_: Exception) {
            return
        }
        val identity = state.optJSONObject("identity")
        val editor = p().edit()
        val serverUrl = state.optString("server_url")
        if (serverUrl.isNotBlank()) {
            editor.putString(KEY_SERVER_URL, serverUrl.trimEnd('/'))
        }
        editor.putString(KEY_DEVICE_ID, identity?.optString("device_id") ?: "")
        val displayName = identity?.optString("display_name") ?: ""
        if (displayName.isNotBlank()) {
            editor.putString(KEY_DEVICE_NAME, displayName)
        }
        editor.putString(KEY_GROUP_ID, state.optString("group_id"))
        editor.putLong(KEY_LAST_CURSOR, state.optLong("cursor"))
        editor.putString(KEY_PEERS, state.optJSONArray("peers")?.toString() ?: "[]")
        editor.putBoolean(KEY_SYNC_CLIPBOARD, state.optBoolean("sync_clipboard", false))
        editor.putBoolean(KEY_AUTO_WRITE, state.optBoolean("auto_write", false))
        editor.apply()

        val secretEditor = sp().edit()
        val tokenValue = state.optString("token")
        val identityValue = identity?.toString() ?: ""
        secretEditor.putString(KEY_CLIENT_STATE, cipher().encrypt(KEY_CLIENT_STATE, stateJson))
        if (tokenValue.isEmpty()) {
            secretEditor.remove(KEY_TOKEN)
        } else {
            secretEditor.putString(KEY_TOKEN, cipher().encrypt(KEY_TOKEN, tokenValue))
        }
        if (identityValue.isEmpty()) {
            secretEditor.remove(KEY_IDENTITY)
        } else {
            secretEditor.putString(KEY_IDENTITY, cipher().encrypt(KEY_IDENTITY, identityValue))
        }
        secretEditor.apply()
    }
}

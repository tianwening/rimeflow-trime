/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import android.content.Context
import android.content.SharedPreferences

object RimeFlowStore {
    private const val PREFS_NAME = "rimeflow_sync"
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

    private lateinit var prefs: SharedPreferences

    lateinit var appContext: Context
        private set

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        if (::prefs.isInitialized) {
            return
        }
        prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun p(): SharedPreferences {
        check(::prefs.isInitialized) { "RimeFlowStore is not initialized" }
        return prefs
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
        get() = p().getBoolean(KEY_SYNC_CLIPBOARD, true)
        set(value) = p().edit().putBoolean(KEY_SYNC_CLIPBOARD, value).apply()

    var identityJson: String
        get() = p().getString(KEY_IDENTITY, "")!!
        set(value) = p().edit().putString(KEY_IDENTITY, value).apply()

    var token: String
        get() = p().getString(KEY_TOKEN, "")!!
        set(value) = p().edit().putString(KEY_TOKEN, value).apply()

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
        get() = p().getString(KEY_JOIN_SECRET, "")!!
        set(value) = p().edit().putString(KEY_JOIN_SECRET, value).apply()

    var joinInviteId: String
        get() = p().getString(KEY_JOIN_INVITE_ID, "")!!
        set(value) = p().edit().putString(KEY_JOIN_INVITE_ID, value).apply()

    var joinInvitePayload: String
        get() = p().getString(KEY_JOIN_INVITE_PAYLOAD, "")!!
        set(value) = p().edit().putString(KEY_JOIN_INVITE_PAYLOAD, value).apply()

    fun clearJoinState() {
        p().edit()
            .putString(KEY_JOIN_REQUEST_ID, "")
            .putString(KEY_JOIN_SECRET, "")
            .putString(KEY_JOIN_INVITE_ID, "")
            .putString(KEY_JOIN_INVITE_PAYLOAD, "")
            .apply()
    }
}

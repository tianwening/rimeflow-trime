/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import android.content.Context
import org.json.JSONObject

/**
 * Thin Kotlin facade over the stateful Rust `SyncClient` (see
 * packages/sync-core/src/ffi.rs and include/rimeflow_core.h).
 *
 * Every state transition, retry counter, dedup cache, cursor and encryption
 * step lives in Rust. This object only forwards calls, serialises access to
 * the JNI handle, and persists the exported [ClientState] after each call.
 */
object RimeFlowCore {
    private var handle = 0L

    private var initialized = false

    /**
     * Records the application context. The native client (and therefore the
     * shared library) is created lazily on first use, so app startup does not
     * touch JNI or sync state unless synchronization is actually used.
     */
    @Synchronized
    fun init(context: Context) {
        RimeFlowStore.init(context)
        initialized = true
    }

    private fun createHandleLocked() {
        check(initialized) { "RimeFlowCore is not initialized" }
        if (handle != 0L) {
            return
        }
        val stateJson = RimeFlowStore.loadClientStateJson()
        handle = RimeFlowNative.clientNew(stateJson)
        if (handle == 0L) {
            handle = RimeFlowNative.clientNew(sanitizeStateJson(stateJson))
        }
        if (handle == 0L) {
            handle = RimeFlowNative.clientNew("{}")
        }
        check(handle != 0L) { "failed to create RimeFlow core client" }
        persistLocked()
    }

    private fun sanitizeStateJson(stateJson: String): String = try {
        val state = JSONObject(stateJson)
        val url = state.optString("server_url")
        if (url.isNotBlank() && !url.startsWith("http://") && !url.startsWith("https://")) {
            state.put("server_url", "")
        }
        state.toString()
    } catch (_: Exception) {
        "{}"
    }

    @Synchronized
    private fun invoke(call: (Long) -> String): JSONObject {
        createHandleLocked()
        val result =
            try {
                JSONObject(call(handle))
            } catch (_: Exception) {
                JSONObject().put("ok", false).put("error", "invalid_response")
            }
        persistLocked()
        return result
    }

    private fun persistLocked() {
        if (handle == 0L) {
            return
        }
        val exported =
            try {
                JSONObject(RimeFlowNative.clientExportState(handle))
            } catch (_: Exception) {
                null
            } ?: return
        if (!exported.optBoolean("ok")) {
            return
        }
        val state = exported.optJSONObject("state") ?: return
        RimeFlowStore.saveClientState(state.toString())
    }

    private fun frameOf(result: JSONObject): String = if (result.optBoolean("ok")) result.optString("frame") else ""

    fun exportState(): JSONObject = invoke { RimeFlowNative.clientExportState(it) }

    fun status(): JSONObject = invoke { RimeFlowNative.clientStatus(it) }

    fun currentStatus(): JSONObject = status().optJSONObject("status") ?: JSONObject()

    fun currentCursor(): Long = currentStatus().optLong("cursor")

    fun setOptions(
        syncClipboard: Boolean,
        autoWrite: Boolean,
    ): JSONObject = invoke {
        RimeFlowNative.clientSetOptions(
            it,
            if (syncClipboard) 1 else 0,
            if (autoWrite) 1 else 0,
        )
    }

    fun start(): JSONObject = invoke { RimeFlowNative.clientStart(it) }

    fun stop(): JSONObject = invoke { RimeFlowNative.clientStop(it) }

    fun wsDisconnected(): JSONObject = invoke { RimeFlowNative.clientWsDisconnected(it) }

    fun handleWsFrame(
        frameJson: String,
        nowUnixMs: Long,
    ): JSONObject = invoke { RimeFlowNative.clientHandleWsFrame(it, frameJson, nowUnixMs) }

    fun wsAckFrame(serverSequence: Long): String = frameOf(invoke { RimeFlowNative.clientWsAckFrame(it, serverSequence) })

    fun wsPendingFrame(
        after: Long,
        limit: Int = 100,
    ): String = frameOf(invoke { RimeFlowNative.clientWsPendingFrame(it, after, limit) })

    fun wsPingFrame(): String = frameOf(invoke { RimeFlowNative.clientWsPingFrame(it) })

    fun handleHttpError(
        status: Int,
        errorCode: String,
    ): JSONObject = invoke { RimeFlowNative.clientHandleHttpError(it, status, errorCode) }

    fun recordRemoteWrite(
        text: String,
        nowUnixMs: Long,
    ): JSONObject = invoke { RimeFlowNative.clientRecordRemoteWrite(it, text, nowUnixMs) }

    fun prepareClipboardSend(
        text: String,
        nowUnixMs: Long,
        sourceApp: String = "",
    ): JSONObject = invoke { RimeFlowNative.clientPrepareClipboardSend(it, text, nowUnixMs, sourceApp) }

    fun queueClipboardSend(
        text: String,
        nowUnixMs: Long,
        sourceApp: String = "",
    ): JSONObject = invoke { RimeFlowNative.clientQueueClipboardSend(it, text, nowUnixMs, sourceApp) }

    fun prepareOutboxFlush(): JSONObject = invoke { RimeFlowNative.clientPrepareOutboxFlush(it) }

    fun applyOutboxResponse(
        messageId: String,
        status: Int,
        body: String,
    ): JSONObject = invoke { RimeFlowNative.clientApplyOutboxResponse(it, messageId, status, body) }

    fun prepareRegister(
        serverUrl: String,
        displayName: String,
        platform: String = "android",
    ): JSONObject = invoke { RimeFlowNative.clientPrepareRegister(it, serverUrl, displayName, platform) }

    fun applyRegister(
        identityJson: String,
        status: Int,
        body: String,
    ): JSONObject = invoke { RimeFlowNative.clientApplyRegister(it, identityJson, status, body) }

    fun prepareCreateInvite(
        nowUnixMs: Long,
        ttlMs: Long = 0L,
    ): JSONObject = invoke { RimeFlowNative.clientPrepareCreateInvite(it, nowUnixMs, ttlMs) }

    fun prepareGetInvite(inviteId: String): JSONObject = invoke { RimeFlowNative.clientPrepareGetInvite(it, inviteId) }

    fun prepareJoinInvite(
        serverUrl: String,
        identityJson: String,
        inviteId: String,
        inviteSecret: String,
        invitePayload: String,
        nowUnixMs: Long,
    ): JSONObject = invoke {
        RimeFlowNative.clientPrepareJoinInvite(
            it,
            serverUrl,
            identityJson,
            inviteId,
            inviteSecret,
            invitePayload,
            nowUnixMs,
        )
    }

    fun applyJoin(
        inviteId: String,
        invitePayload: String,
        status: Int,
        body: String,
    ): JSONObject = invoke { RimeFlowNative.clientApplyJoin(it, inviteId, invitePayload, status, body) }

    fun preparePollJoinStatus(attemptJson: String): JSONObject = invoke { RimeFlowNative.clientPreparePollJoinStatus(it, attemptJson) }

    fun applyJoinStatus(
        attemptJson: String,
        status: Int,
        body: String,
    ): JSONObject = invoke { RimeFlowNative.clientApplyJoinStatus(it, attemptJson, status, body) }

    fun prepareListPairingRequests(inviteId: String): JSONObject = invoke { RimeFlowNative.clientPrepareListPairingRequests(it, inviteId) }

    fun parsePairingRequests(
        status: Int,
        body: String,
    ): JSONObject = invoke { RimeFlowNative.clientParsePairingRequests(it, status, body) }

    fun prepareConfirmRequest(
        inviteId: String,
        requestId: String,
        joinPayload: String,
        nowUnixMs: Long,
    ): JSONObject = invoke {
        RimeFlowNative.clientPrepareConfirmRequest(it, inviteId, requestId, joinPayload, nowUnixMs)
    }

    fun prepareListDevices(): JSONObject = invoke { RimeFlowNative.clientPrepareListDevices(it) }

    fun applyDevices(
        status: Int,
        body: String,
    ): JSONObject = invoke { RimeFlowNative.clientApplyDevices(it, status, body) }

    fun prepareRevokeDevice(targetDeviceId: String): JSONObject = invoke { RimeFlowNative.clientPrepareRevokeDevice(it, targetDeviceId) }

    fun applyRevoke(
        targetDeviceId: String,
        status: Int,
        body: String,
    ): JSONObject = invoke { RimeFlowNative.clientApplyRevoke(it, targetDeviceId, status, body) }

    fun preparePending(limit: Int = 100): JSONObject = invoke { RimeFlowNative.clientPreparePending(it, limit) }

    fun processPending(
        status: Int,
        body: String,
        nowUnixMs: Long,
    ): JSONObject = invoke { RimeFlowNative.clientProcessPending(it, status, body, nowUnixMs) }

    fun prepareAck(serverSequence: Long): JSONObject = invoke { RimeFlowNative.clientPrepareAck(it, serverSequence) }

    fun applyAck(
        status: Int,
        body: String,
    ): JSONObject = invoke { RimeFlowNative.clientApplyAck(it, status, body) }

    fun prepareSyncStatus(): JSONObject = invoke { RimeFlowNative.clientPrepareSyncStatus(it) }

    fun applySyncStatus(
        status: Int,
        body: String,
    ): JSONObject = invoke { RimeFlowNative.clientApplySyncStatus(it, status, body) }

    /**
     * Refreshes the device list through the core (`GET /api/v1/devices`).
     * Returns the `apply_devices` JSON envelope.
     */
    fun refreshPeers(): JSONObject {
        val prepared = prepareListDevices()
        if (!prepared.optBoolean("ok")) {
            return prepared
        }
        val request = prepared.optJSONObject("request") ?: return failure("missing_request")
        val response =
            try {
                RimeFlowHttp.execute(request)
            } catch (_: Exception) {
                return failure("transport_error")
            }
        return applyDevices(response.status, response.body)
    }

    /**
     * Executes a core-built HTTP request. Non-2xx responses are reported back
     * to the core so 401 / revoked errors become fatal auth failures.
     */
    fun execute(request: JSONObject): RimeFlowHttpResult {
        val result = RimeFlowHttp.execute(request)
        if (result.status !in 200..299) {
            handleHttpError(result.status, result.errorCode())
        }
        return result
    }

    private fun failure(code: String): JSONObject = JSONObject().put("ok", false).put("error", code)
}

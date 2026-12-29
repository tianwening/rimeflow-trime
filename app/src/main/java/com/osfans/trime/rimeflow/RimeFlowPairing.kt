/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pairing flow adapter. All invite payloads, join/confirm signatures and
 * pairing HTTP request construction happen in the Rust sync core; this object
 * only executes the returned requests and surfaces the results to the UI.
 */
object RimeFlowPairing {
    private fun unwrap(result: JSONObject): JSONObject {
        if (!result.optBoolean("ok")) {
            throw RimeFlowApiException(result.optString("error").ifBlank { "unknown_error" })
        }
        return result
    }

    fun ensureLocalIdentity(displayName: String): JSONObject {
        val existing = RimeFlowCore.exportState().optJSONObject("state")?.optJSONObject("identity")
        if (existing != null) {
            return existing
        }
        val name = displayName.ifBlank { "Android 设备" }
        val generated = JSONObject(RimeFlowNative.generateIdentity(name, "android"))
        if (!generated.optBoolean("ok")) {
            throw RimeFlowApiException("identity_failed: ${generated.optString("error")}")
        }
        return generated.getJSONObject("identity")
    }

    fun initDevice(serverUrl: String, displayName: String): JSONObject {
        val name = displayName.ifBlank { "Android 设备" }
        val prepared = unwrap(RimeFlowCore.prepareRegister(serverUrl.trim(), name))
        val identity = prepared.getJSONObject("identity")
        val request = prepared.getJSONObject("request")
        val response = RimeFlowCore.execute(request)
        unwrap(RimeFlowCore.applyRegister(identity.toString(), response.status, response.body))
        refreshPeers()
        return identity
    }

    fun refreshPeers(): JSONArray {
        val result = RimeFlowCore.refreshPeers()
        unwrap(result)
        return result.optJSONArray("devices") ?: JSONArray()
    }

    fun createInvite(): JSONObject {
        val prepared = unwrap(RimeFlowCore.prepareCreateInvite(System.currentTimeMillis(), 0L))
        val invite = prepared.getJSONObject("invite")
        val request = prepared.getJSONObject("request")
        val response = RimeFlowCore.execute(request)
        if (response.status !in 200..299) {
            throw RimeFlowApiException("HTTP ${response.status}: ${response.errorCode()}")
        }
        val inviteId = invite.getString("invite_id")
        RimeFlowStore.lastInviteId = inviteId
        return JSONObject()
            .put("invite_id", inviteId)
            .put("invite_secret", invite.getString("invite_secret"))
            .put("invite_payload", invite.getString("invite_payload"))
            .put("expires_at_unix_ms", invite.getLong("expires_at_unix_ms"))
    }

    fun acceptInvite(
        serverUrl: String,
        inviteId: String,
        inviteSecret: String,
        invitePayload: String,
        displayName: String,
    ): JSONObject {
        val identity = ensureLocalIdentity(displayName)
        val prepared =
            unwrap(
                RimeFlowCore.prepareJoinInvite(
                    serverUrl.trim(),
                    identity.toString(),
                    inviteId,
                    inviteSecret,
                    invitePayload,
                    System.currentTimeMillis(),
                ),
            )
        val request = prepared.getJSONObject("request")
        val response = RimeFlowCore.execute(request)
        val applied =
            unwrap(RimeFlowCore.applyJoin(inviteId, invitePayload, response.status, response.body))
        val attempt = applied.getJSONObject("attempt")
        RimeFlowStore.joinAttemptJson = attempt.toString()
        return JSONObject()
            .put("request_id", attempt.getString("request_id"))
            .put("status", "pending")
    }

    fun pollJoinResult(): JSONObject {
        val attemptJson = RimeFlowStore.joinAttemptJson
        if (attemptJson.isBlank()) {
            throw RimeFlowApiException("没有待确认的加入请求")
        }
        val prepared = unwrap(RimeFlowCore.preparePollJoinStatus(attemptJson))
        val request = prepared.getJSONObject("request")
        val response = RimeFlowCore.execute(request)
        val applied = unwrap(RimeFlowCore.applyJoinStatus(attemptJson, response.status, response.body))
        val outcome = applied.getJSONObject("outcome")
        val status = outcome.optString("status")
        if (status != "confirmed") {
            return JSONObject().put("status", status)
        }
        val tokenDelivered =
            try {
                val body = JSONObject(response.body)
                !body.isNull("token") && body.optString("token").isNotEmpty()
            } catch (_: Exception) {
                false
            }
        if (!tokenDelivered) {
            return JSONObject().put("status", "confirmed").put("token_delivered", false)
        }
        val devices = refreshPeers()
        RimeFlowStore.clearJoinState()
        return JSONObject()
            .put("status", "confirmed")
            .put("token_delivered", true)
            .put("group_id", outcome.optString("group_id"))
            .put("device_count", devices.length())
    }

    fun listPendingRequests(inviteId: String): JSONArray {
        val prepared = unwrap(RimeFlowCore.prepareListPairingRequests(inviteId))
        val request = prepared.getJSONObject("request")
        val response = RimeFlowCore.execute(request)
        val parsed = unwrap(RimeFlowCore.parsePairingRequests(response.status, response.body))
        return parsed.optJSONArray("requests") ?: JSONArray()
    }

    fun confirmRequest(
        inviteId: String,
        requestId: String,
        joinPayload: String,
    ): JSONObject {
        val prepared =
            unwrap(
                RimeFlowCore.prepareConfirmRequest(
                    inviteId,
                    requestId,
                    joinPayload,
                    System.currentTimeMillis(),
                ),
            )
        val request = prepared.getJSONObject("request")
        val response = RimeFlowCore.execute(request)
        if (response.status !in 200..299) {
            throw RimeFlowApiException("HTTP ${response.status}: ${response.errorCode()}")
        }
        refreshPeers()
        return try {
            JSONObject(response.body)
        } catch (_: Exception) {
            JSONObject()
        }
    }
}

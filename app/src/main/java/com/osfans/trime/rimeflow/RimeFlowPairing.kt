/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import org.json.JSONArray
import org.json.JSONObject

object RimeFlowPairing {
    fun ensureLocalIdentity(displayName: String): JSONObject {
        val existing = RimeFlowStore.identityJson
        if (existing.isNotEmpty()) {
            return JSONObject(existing)
        }
        val name = displayName.ifBlank { "Android 设备" }
        val generated = JSONObject(RimeFlowNative.generateIdentity(name, "android"))
        if (!generated.optBoolean("ok")) {
            throw RimeFlowApiException("identity_failed: ${generated.optString("error")}")
        }
        val identity = generated.getJSONObject("identity")
        RimeFlowStore.identityJson = identity.toString()
        RimeFlowStore.deviceId = identity.getString("device_id")
        RimeFlowStore.deviceName = identity.getString("display_name")
        return identity
    }

    fun initDevice(serverUrl: String, displayName: String): JSONObject {
        RimeFlowStore.serverUrl = serverUrl
        val identity = ensureLocalIdentity(displayName)
        val registered = RimeFlowApi.registerDevice(identity)
        RimeFlowStore.token = registered.getString("token")
        RimeFlowStore.groupId = registered.getString("group_id")
        refreshPeers(RimeFlowStore.token)
        return identity
    }

    fun refreshPeers(token: String): JSONArray {
        val devices = RimeFlowApi.listDevices(token).optJSONArray("devices") ?: JSONArray()
        RimeFlowStore.peersJson = devices.toString()
        return devices
    }

    fun createInvite(): JSONObject {
        val token = RimeFlowStore.token
        if (token.isEmpty()) {
            throw RimeFlowApiException("请先初始化或加入设备组")
        }
        val created =
            JSONObject(
                RimeFlowNative.createInvite(
                    RimeFlowStore.identityJson,
                    System.currentTimeMillis(),
                    0L,
                ),
            )
        if (!created.optBoolean("ok")) {
            throw RimeFlowApiException("invite_failed: ${created.optString("error")}")
        }
        val invite = created.getJSONObject("invite")
        val inviteId = invite.getString("invite_id")
        val body =
            JSONObject()
                .put("invite_id", inviteId)
                .put("invite_hash", invite.getString("invite_hash"))
                .put("invite_payload", invite.getString("invite_payload"))
                .put("expires_at", invite.getLong("expires_at_unix_ms"))
        RimeFlowApi.createInvite(token, body)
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
        RimeFlowStore.serverUrl = serverUrl
        val identity = ensureLocalIdentity(displayName)
        val accepted =
            JSONObject(
                RimeFlowNative.acceptInvite(
                    identity.toString(),
                    inviteId,
                    invitePayload,
                    System.currentTimeMillis(),
                ),
            )
        if (!accepted.optBoolean("ok")) {
            throw RimeFlowApiException("accept_failed: ${accepted.optString("error")}")
        }
        val joinPayload = accepted.getString("join_payload")
        val body =
            JSONObject()
                .put("device_id", identity.getString("device_id"))
                .put("display_name", identity.getString("display_name"))
                .put("platform", identity.getString("platform"))
                .put("ed25519_public_key", identity.getString("ed25519_public_key"))
                .put("x25519_public_key", identity.getString("x25519_public_key"))
                .put("invite_secret", inviteSecret)
                .put("join_payload", joinPayload)
        val joined = RimeFlowApi.joinInvite(inviteId, body)
        RimeFlowStore.joinRequestId = joined.getString("request_id")
        RimeFlowStore.joinSecret = joined.getString("request_secret")
        RimeFlowStore.joinInviteId = inviteId
        RimeFlowStore.joinInvitePayload = invitePayload
        return joined
    }

    fun pollJoinResult(): JSONObject {
        val requestId = RimeFlowStore.joinRequestId
        val secret = RimeFlowStore.joinSecret
        if (requestId.isEmpty() || secret.isEmpty()) {
            throw RimeFlowApiException("没有待确认的加入请求")
        }
        val poll = RimeFlowApi.getPairingRequest(requestId, secret)
        val status = poll.optString("status")
        if (status != "confirmed") {
            return JSONObject().put("status", status)
        }
        val token = poll.opt("token") as? String ?: ""
        val confirmPayload = poll.opt("confirm_payload") as? String ?: ""
        if (token.isEmpty() || confirmPayload.isEmpty()) {
            return JSONObject().put("status", "confirmed").put("token_delivered", false)
        }
        val identity = JSONObject(RimeFlowStore.identityJson)
        val verified =
            JSONObject(
                RimeFlowNative.verifyConfirm(
                    RimeFlowStore.joinInvitePayload,
                    identity.getString("device_id"),
                    confirmPayload,
                ),
            )
        if (!verified.optBoolean("ok")) {
            throw RimeFlowApiException("verify_failed: ${verified.optString("error")}")
        }
        val result = verified.getJSONObject("verified")
        RimeFlowStore.token = token
        RimeFlowStore.groupId = result.getString("group_id")
        val devices = refreshPeers(token)
        RimeFlowStore.clearJoinState()
        return JSONObject()
            .put("status", "confirmed")
            .put("group_id", RimeFlowStore.groupId)
            .put("device_count", devices.length())
    }

    fun listPendingRequests(inviteId: String): JSONArray {
        val response = RimeFlowApi.listPairingRequests(RimeFlowStore.token, inviteId)
        return response.optJSONArray("requests") ?: JSONArray()
    }

    fun confirmRequest(
        inviteId: String,
        requestId: String,
        joinPayload: String,
    ): JSONObject {
        val confirmed =
            JSONObject(
                RimeFlowNative.confirmInvite(
                    RimeFlowStore.identityJson,
                    inviteId,
                    RimeFlowStore.groupId,
                    joinPayload,
                    System.currentTimeMillis(),
                ),
            )
        if (!confirmed.optBoolean("ok")) {
            throw RimeFlowApiException("confirm_failed: ${confirmed.optString("error")}")
        }
        val response =
            RimeFlowApi.confirmRequest(
                RimeFlowStore.token,
                requestId,
                confirmed.getString("confirm_payload"),
            )
        refreshPeers(RimeFlowStore.token)
        return response
    }
}

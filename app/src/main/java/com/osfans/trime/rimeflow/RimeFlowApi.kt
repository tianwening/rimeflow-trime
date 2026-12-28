/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class RimeFlowApiException(message: String) : Exception(message)

object RimeFlowApi {
    private fun request(
        method: String,
        path: String,
        token: String? = null,
        body: JSONObject? = null,
    ): JSONObject {
        val url = URL(RimeFlowStore.serverUrl + path)
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 8_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            if (!token.isNullOrEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer $token")
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json =
                if (text.isBlank()) {
                    JSONObject()
                } else {
                    try {
                        JSONObject(text)
                    } catch (_: Exception) {
                        JSONObject().put("error", "invalid_response")
                    }
                }
            if (status !in 200..299) {
                throw RimeFlowApiException("HTTP $status: ${json.optString("error", "request_failed")}")
            }
            return json
        } finally {
            connection.disconnect()
        }
    }

    fun registerDevice(identity: JSONObject): JSONObject =
        request(
            "POST",
            "/api/v1/devices/register",
            body =
                JSONObject()
                    .put("device_id", identity.getString("device_id"))
                    .put("display_name", identity.getString("display_name"))
                    .put("platform", identity.getString("platform"))
                    .put("ed25519_public_key", identity.getString("ed25519_public_key"))
                    .put("x25519_public_key", identity.getString("x25519_public_key")),
        )

    fun createInvite(token: String, invite: JSONObject): JSONObject =
        request("POST", "/api/v1/pairing/invites", token, invite)

    fun joinInvite(inviteId: String, body: JSONObject): JSONObject =
        request("POST", "/api/v1/pairing/invites/${encode(inviteId)}/join", body = body)

    fun getPairingRequest(requestId: String, secret: String): JSONObject =
        request(
            "GET",
            "/api/v1/pairing/requests/${encode(requestId)}?secret=${encode(secret)}",
        )

    fun listPairingRequests(token: String, inviteId: String): JSONObject =
        request(
            "GET",
            "/api/v1/pairing/requests?invite_id=${encode(inviteId)}",
            token,
        )

    fun confirmRequest(token: String, requestId: String, confirmPayload: String): JSONObject =
        request(
            "POST",
            "/api/v1/pairing/requests/${encode(requestId)}/confirm",
            token,
            JSONObject().put("confirm_payload", confirmPayload),
        )

    fun listDevices(token: String): JSONObject = request("GET", "/api/v1/devices", token)

    fun sendMessage(token: String, envelope: JSONObject): JSONObject =
        request("POST", "/api/v1/messages", token, envelope)

    fun pendingMessages(token: String, after: Long, limit: Int = 100): JSONObject =
        request("GET", "/api/v1/messages/pending?after=$after&limit=$limit", token)

    fun ackMessage(token: String, serverSequence: Long): JSONObject =
        request(
            "POST",
            "/api/v1/messages/ack",
            token,
            JSONObject().put("server_sequence", serverSequence),
        )

    fun syncStatus(token: String): JSONObject = request("GET", "/api/v1/sync/status", token)

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}

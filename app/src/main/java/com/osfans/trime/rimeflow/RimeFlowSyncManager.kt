/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.osfans.trime.data.db.ClipboardHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object RimeFlowSyncManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client =
        OkHttpClient
            .Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val seenMessages =
        object : LinkedHashMap<String, Boolean>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 512
        }

    @Volatile private var started = false

    @Volatile private var connected = false

    @Volatile private var fatalAuthError = false

    @Volatile private var statusText = "未连接"

    @Volatile private var cursor = 0L

    @Volatile private var ignoreClipboardText: String? = null

    @Volatile private var lastLocalText: String? = null

    @Volatile private var lastLocalAt = 0L
    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0
    private var listener: ((String) -> Unit)? = null

    fun init(context: Context) {
        RimeFlowStore.init(context)
        cursor = RimeFlowStore.lastCursor
    }

    fun setStatusListener(callback: ((String) -> Unit)?) {
        listener = callback
        callback?.invoke(statusText)
    }

    fun currentStatus(): String = statusText

    fun onImeStarted() {
        if (RimeFlowStore.enabled && RimeFlowStore.token.isNotEmpty()) {
            start()
        }
    }

    fun onImeStopped() {
        stop()
    }

    fun restart() {
        stop()
        if (RimeFlowStore.enabled && RimeFlowStore.token.isNotEmpty()) {
            start()
        }
    }

    @Synchronized
    fun start() {
        if (started) {
            return
        }
        if (!RimeFlowStore.enabled || RimeFlowStore.token.isEmpty()) {
            updateStatus("同步未开启")
            return
        }
        started = true
        fatalAuthError = false
        reconnectAttempt = 0
        cursor = maxOf(cursor, RimeFlowStore.lastCursor)
        updateStatus("连接中…")
        connectWebSocket()
    }

    @Synchronized
    fun stop() {
        started = false
        connected = false
        reconnectJob?.cancel()
        reconnectJob = null
        socket?.close(1000, "stopped")
        socket = null
        updateStatus("已停止")
    }

    fun onLocalClipboard(text: String) {
        if (!RimeFlowStore.enabled || !RimeFlowStore.syncClipboard) {
            return
        }
        val now = System.currentTimeMillis()
        if (text == lastLocalText && now - lastLocalAt < 1_500L) {
            return
        }
        lastLocalText = text
        lastLocalAt = now
        val ignored = ignoreClipboardText
        if (ignored != null && ignored == text) {
            ignoreClipboardText = null
            return
        }
        if (RimeFlowStore.token.isEmpty() || RimeFlowStore.identityJson.isEmpty()) {
            return
        }
        scope.launch {
            try {
                sendClipboardText(text)
            } catch (_: Exception) {
                updateStatus("发送失败，等待重试")
            }
        }
    }

    private fun wsUrl(): String {
        val base = RimeFlowStore.serverUrl
        return when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://") + "/ws"
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://") + "/ws"
            else -> "ws://$base/ws"
        }
    }

    @Synchronized
    private fun connectWebSocket() {
        if (!started) {
            return
        }
        val token = RimeFlowStore.token
        val request = Request.Builder().url(wsUrl()).build()
        val webSocket =
            client.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(
                            JSONObject()
                                .put("type", "hello")
                                .put("protocol_version", 1)
                                .put("token", token)
                                .toString(),
                        )
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        handleFrame(text)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (socket === webSocket) {
                            socket = null
                            connected = false
                            scheduleReconnect()
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (socket === webSocket) {
                            socket = null
                            connected = false
                            scheduleReconnect()
                        }
                    }
                },
            )
        socket = webSocket
    }

    @Synchronized
    private fun scheduleReconnect() {
        if (!started || fatalAuthError || reconnectJob?.isActive == true) {
            return
        }
        updateStatus("连接断开，重试中…")
        val delayMs = minOf(60_000L, 1_000L shl minOf(reconnectAttempt, 6))
        reconnectAttempt += 1
        reconnectJob =
            scope.launch {
                delay(delayMs)
                if (started && !fatalAuthError) {
                    connectWebSocket()
                }
            }
    }

    private fun handleFrame(text: String) {
        val frame = try {
            JSONObject(text)
        } catch (_: Exception) {
            return
        }
        when (frame.optString("type")) {
            "hello_ok" -> {
                reconnectAttempt = 0
                connected = true
                cursor = maxOf(cursor, frame.optLong("cursor", 0L), RimeFlowStore.lastCursor)
                updateStatus("已连接")
                socket?.send(
                    JSONObject()
                        .put("type", "pending")
                        .put("after", cursor)
                        .put("limit", 100)
                        .toString(),
                )
            }

            "message" -> {
                val sequence = frame.optLong("server_sequence")
                val envelope = frame.optJSONObject("envelope")
                scope.launch { processIncoming(sequence, envelope) }
            }

            "pending_result" -> {
                val messages = frame.optJSONArray("messages") ?: return
                scope.launch {
                    var maxSequence = cursor
                    for (index in 0 until messages.length()) {
                        val item = messages.optJSONObject(index) ?: continue
                        val sequence = item.optLong("server_sequence")
                        processIncoming(sequence, item.optJSONObject("envelope"))
                        maxSequence = maxOf(maxSequence, sequence)
                    }
                    if (maxSequence > cursor || messages.length() > 0) {
                        ack(maxSequence)
                    }
                }
            }

            "error" -> {
                val code = frame.optString("code")
                if (code == "unauthorized_device" || code == "device_revoked") {
                    fatalAuthError = true
                    started = false
                    updateStatus("设备未授权，请重新配对")
                    socket?.close(1008, code)
                } else {
                    updateStatus("服务端错误: $code")
                }
            }
        }
    }

    private suspend fun processIncoming(sequence: Long, envelope: JSONObject?) {
        if (envelope == null || sequence <= 0) {
            return
        }
        val messageId = envelope.optString("message_id")
        if (messageId.isNotEmpty()) {
            val duplicate =
                synchronized(seenMessages) {
                    if (seenMessages.containsKey(messageId)) {
                        true
                    } else {
                        seenMessages[messageId] = true
                        false
                    }
                }
            if (duplicate) {
                ack(sequence)
                return
            }
        }
        val senderId = envelope.optString("sender_device_id")
        var sender = findPeer(senderId)
        if (sender == null) {
            try {
                RimeFlowPairing.refreshPeers(RimeFlowStore.token)
                sender = findPeer(senderId)
            } catch (_: Exception) {
                sender = null
            }
        }
        if (sender == null) {
            return
        }
        val opened =
            JSONObject(
                RimeFlowNative.openEnvelope(
                    RimeFlowStore.identityJson,
                    peerPublicJson(sender).toString(),
                    envelope.toString(),
                ),
            )
        if (!opened.optBoolean("ok")) {
            updateStatus("解密失败: ${opened.optString("error")}")
            ack(sequence)
            return
        }
        val payload = try {
            JSONObject(opened.optString("plaintext"))
        } catch (_: Exception) {
            null
        }
        if (payload == null) {
            ack(sequence)
            return
        }
        val text = payload.optString("text")
        if (text.isEmpty()) {
            ack(sequence)
            return
        }
        val copiedAt = payload.optLong("copied_at_unix_ms", System.currentTimeMillis())
        ClipboardHelper.insertRemote(text, copiedAt)
        val senderName = sender.optString("display_name").ifBlank { sender.optString("device_id") }
        updateStatus("已同步来自 $senderName 的剪贴板")
        if (RimeFlowStore.autoWrite) {
            ignoreClipboardText = text
            mainHandler.post {
                try {
                    val manager =
                        RimeFlowStore.appContext
                            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    manager.setPrimaryClip(ClipData.newPlainText("RimeFlow", text))
                } catch (_: Exception) {
                    ignoreClipboardText = null
                }
            }
        }
        ack(sequence)
    }

    private suspend fun ack(sequence: Long) {
        if (sequence <= cursor && sequence <= RimeFlowStore.lastCursor) {
            return
        }
        try {
            RimeFlowApi.ackMessage(RimeFlowStore.token, sequence)
            cursor = maxOf(cursor, sequence)
            RimeFlowStore.lastCursor = cursor
        } catch (_: Exception) {
            // The next reconnect replays pending messages; text inserts are idempotent.
        }
    }

    private suspend fun sendClipboardText(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > 64 * 1024) {
            return
        }
        val identity = RimeFlowStore.identityJson
        val groupId = RimeFlowStore.groupId
        if (identity.isEmpty() || groupId.isEmpty()) {
            return
        }
        var peers = activePeers()
        if (peers.isEmpty()) {
            RimeFlowPairing.refreshPeers(RimeFlowStore.token)
            peers = activePeers()
        }
        if (peers.isEmpty()) {
            return
        }
        val payload =
            JSONObject()
                .put("version", 1)
                .put("content_type", "text_plain")
                .put("text", text)
                .put("digest_sha256", sha256Hex(bytes))
                .put("byte_len", bytes.size.toLong())
                .put("copied_at_unix_ms", System.currentTimeMillis())
                .toString()
                .toByteArray(Charsets.UTF_8)
        for (peer in peers) {
            val sealed =
                JSONObject(
                    RimeFlowNative.sealEnvelope(
                        identity,
                        peerPublicJson(peer).toString(),
                        groupId,
                        "clipboard",
                        payload,
                        System.currentTimeMillis(),
                        0L,
                    ),
                )
            if (!sealed.optBoolean("ok")) {
                continue
            }
            RimeFlowApi.sendMessage(RimeFlowStore.token, sealed.getJSONObject("envelope"))
        }
    }

    private fun activePeers(): List<JSONObject> {
        val result = ArrayList<JSONObject>()
        val array = parsePeers()
        for (index in 0 until array.length()) {
            val peer = array.optJSONObject(index) ?: continue
            if (peer.optString("device_id") == RimeFlowStore.deviceId) {
                continue
            }
            if (peer.optString("status") != "active") {
                continue
            }
            result.add(peer)
        }
        return result
    }

    private fun findPeer(deviceId: String): JSONObject? {
        if (deviceId.isEmpty()) {
            return null
        }
        val array = parsePeers()
        for (index in 0 until array.length()) {
            val peer = array.optJSONObject(index) ?: continue
            if (peer.optString("device_id") == deviceId) {
                return peer
            }
        }
        return null
    }

    private fun parsePeers(): JSONArray = try {
        JSONArray(RimeFlowStore.peersJson)
    } catch (_: Exception) {
        JSONArray()
    }

    private fun peerPublicJson(peer: JSONObject): JSONObject = JSONObject()
        .put("device_id", peer.getString("device_id"))
        .put("ed25519_public_key", peer.getString("ed25519_public_key"))
        .put("x25519_public_key", peer.getString("x25519_public_key"))

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val builder = StringBuilder(digest.size * 2)
        for (byte in digest) {
            builder.append("%02x".format(byte))
        }
        return builder.toString()
    }

    private fun updateStatus(value: String) {
        statusText = value
        val callback = listener
        if (callback != null) {
            mainHandler.post { callback(value) }
        }
    }
}

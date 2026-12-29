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
import org.json.JSONObject

/**
 * Android transport adapter for the shared Rust sync core.
 *
 * The state machine (WebSocket lifecycle, reconnect backoff, cursor, ACK,
 * message dedup, echo suppression, encryption, pairing) lives in
 * `rimeflow-sync-core`. This object only performs OkHttp calls, writes the
 * Android clipboard / clipboard history, persists snapshots and reports
 * status text.
 */
object RimeFlowSyncManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wsClient: OkHttpClient = RimeFlowHttp.newWebSocketClient()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var started = false

    @Volatile private var socket: WebSocket? = null

    @Volatile private var statusText = "未连接"

    @Volatile private var listener: ((String) -> Unit)? = null

    private var reconnectJob: Job? = null

    private var socketGeneration: Int = 0

    fun init(context: Context) {
        RimeFlowStore.init(context)
        RimeFlowCore.init(context)
    }

    fun setStatusListener(callback: ((String) -> Unit)?) {
        listener = callback
        callback?.invoke(statusText)
    }

    fun currentStatus(): String = statusText

    fun onImeStarted() {
        if (RimeFlowStore.enabled) {
            start()
        }
    }

    fun onImeStopped() {
        stop()
    }

    fun restart() {
        stop()
        if (RimeFlowStore.enabled) {
            start()
        }
    }

    @Synchronized
    fun start() {
        if (started) {
            return
        }
        if (!RimeFlowStore.enabled) {
            updateStatus("同步未开启")
            return
        }
        val startedResult = RimeFlowCore.start()
        if (!startedResult.optBoolean("ok")) {
            if (startedResult.optString("error") == "auth_revoked") {
                updateStatus("设备未授权，请重新配对")
            } else {
                updateStatus("同步未开启")
            }
            return
        }
        started = true
        reconnectJob?.cancel()
        reconnectJob = null
        updateStatus("连接中…")
        connectWebSocket(startedResult)
    }

    @Synchronized
    fun stop() {
        started = false
        reconnectJob?.cancel()
        reconnectJob = null
        socketGeneration += 1
        val current = socket
        socket = null
        current?.close(1000, "stopped")
        RimeFlowCore.stop()
        updateStatus("已停止")
    }

    fun onLocalClipboard(text: String) {
        if (!RimeFlowStore.enabled) {
            return
        }
        scope.launch {
            try {
                if (!sendClipboardText(text)) {
                    updateStatus("发送失败，等待重试")
                }
            } catch (_: Exception) {
                updateStatus("发送失败，等待重试")
            }
        }
    }

    @Synchronized
    private fun connectWebSocket(startedResult: JSONObject) {
        if (!started) {
            return
        }
        val wsUrl = startedResult.optString("ws_url")
        val helloFrame = startedResult.optString("hello_frame")
        if (wsUrl.isEmpty() || helloFrame.isEmpty()) {
            return
        }
        val generation = socketGeneration + 1
        socketGeneration = generation
        val webSocket =
            wsClient.newWebSocket(
                Request.Builder().url(wsUrl).build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(helloFrame)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (isCurrentSocket(generation)) {
                            handleFrame(text)
                        }
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        onSocketTerminated(generation)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        onSocketTerminated(generation)
                    }
                },
            )
        synchronized(this) {
            if (generation == socketGeneration) {
                socket = webSocket
            }
        }
    }

    @Synchronized
    private fun isCurrentSocket(generation: Int): Boolean = generation == socketGeneration

    private fun onSocketTerminated(generation: Int) {
        val shouldReconnect =
            synchronized(this) {
                if (generation != socketGeneration) {
                    false
                } else {
                    socketGeneration += 1
                    socket = null
                    true
                }
            }
        if (shouldReconnect) {
            scheduleReconnect()
        }
    }

    @Synchronized
    private fun scheduleReconnect() {
        if (!started || reconnectJob?.isActive == true) {
            return
        }
        val result = RimeFlowCore.wsDisconnected()
        if (!result.optBoolean("ok") || result.isNull("delay_ms")) {
            return
        }
        val delayMs = result.optLong("delay_ms")
        updateStatus("连接断开，重试中…")
        reconnectJob =
            scope.launch {
                delay(delayMs)
                reconnect()
            }
    }

    @Synchronized
    private fun reconnect() {
        reconnectJob = null
        if (!started) {
            return
        }
        val startedResult = RimeFlowCore.start()
        if (!startedResult.optBoolean("ok")) {
            if (startedResult.optString("error") == "auth_revoked") {
                started = false
                updateStatus("设备未授权，请重新配对")
            }
            return
        }
        connectWebSocket(startedResult)
    }

    private fun handleFrame(text: String) {
        val frameType =
            try {
                JSONObject(text).optString("type")
            } catch (_: Exception) {
                ""
            }
        val result = RimeFlowCore.handleWsFrame(text, System.currentTimeMillis())
        if (!result.optBoolean("ok")) {
            return
        }
        val actions = result.optJSONArray("actions")
        if (actions != null) {
            for (index in 0 until actions.length()) {
                val action = actions.optJSONObject(index) ?: continue
                dispatch(action)
            }
        }
        if (frameType == "hello_ok") {
            updateStatus("已连接")
        }
    }

    private fun dispatch(action: JSONObject) {
        when (action.optString("action")) {
            "send_frame" -> sendFrame(action.optString("json"))

            "fetch_pending" -> {
                val frame =
                    RimeFlowCore.wsPendingFrame(
                        action.optLong("after"),
                        action.optInt("limit", 100),
                    )
                sendFrame(frame)
            }

            "refresh_peers" -> refreshPeersAndReplay()

            "emit_clipboard" -> emitClipboard(action)

            "ack" -> sendFrame(RimeFlowCore.wsAckFrame(action.optLong("server_sequence")))

            "fatal_auth" -> {
                synchronized(this) { started = false }
                updateStatus("设备未授权，请重新配对")
            }

            "close" -> {
                val code = action.optInt("code", 1000)
                val reason = action.optString("reason")
                val current =
                    synchronized(this) {
                        socketGeneration += 1
                        val held = socket
                        socket = null
                        held
                    }
                current?.close(code, reason)
            }

            "schedule_reconnect" -> scheduleReconnectIn(action.optLong("delay_ms", 0L))

            "server_error" -> updateStatus("服务端错误: ${action.optString("code")}")
        }
    }

    private fun sendFrame(frame: String) {
        if (frame.isEmpty()) {
            return
        }
        socket?.send(frame)
    }

    private fun scheduleReconnectIn(delayMs: Long) {
        synchronized(this) {
            if (!started) {
                return
            }
            reconnectJob?.cancel()
            reconnectJob =
                scope.launch {
                    delay(delayMs)
                    reconnect()
                }
        }
    }

    private fun refreshPeersAndReplay() {
        scope.launch {
            val refreshed = RimeFlowCore.refreshPeers()
            if (!refreshed.optBoolean("ok")) {
                return@launch
            }
            sendFrame(RimeFlowCore.wsPendingFrame(RimeFlowCore.currentCursor(), 100))
        }
    }

    private fun emitClipboard(action: JSONObject) {
        val payload = action.optJSONObject("payload") ?: return
        val text = payload.optString("text")
        if (text.isEmpty()) {
            return
        }
        val copiedAt = payload.optLong("copied_at_unix_ms", System.currentTimeMillis())
        val senderName =
            action.optString("sender_display_name").ifBlank { action.optString("sender_device_id") }
        scope.launch {
            ClipboardHelper.insertRemote(text, copiedAt)
            updateStatus("已同步来自 $senderName 的剪贴板")
        }
        if (action.optBoolean("should_auto_write")) {
            mainHandler.post {
                try {
                    val manager =
                        RimeFlowStore.appContext
                            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    manager.setPrimaryClip(ClipData.newPlainText("RimeFlow", text))
                } catch (_: Exception) {
                    // Auto-write is best-effort; the history entry is already stored.
                }
            }
        }
    }

    private fun sendClipboardText(text: String): Boolean {
        var prepared = RimeFlowCore.prepareClipboardSend(text, System.currentTimeMillis())
        if (!prepared.optBoolean("ok") && prepared.optString("error") == "no_active_peers") {
            if (RimeFlowCore.refreshPeers().optBoolean("ok")) {
                prepared = RimeFlowCore.prepareClipboardSend(text, System.currentTimeMillis())
            }
        }
        if (!prepared.optBoolean("ok")) {
            val code = prepared.optString("error")
            // Oversized text and unconfigured devices are silent no-ops, matching
            // the previous Android behaviour.
            return code == "message_too_large" || code == "not_configured"
        }
        val requests = prepared.optJSONArray("requests") ?: return true
        for (index in 0 until requests.length()) {
            val request = requests.optJSONObject(index) ?: continue
            val result =
                try {
                    RimeFlowCore.execute(request)
                } catch (_: Exception) {
                    return false
                }
            if (result.status !in 200..299) {
                return false
            }
        }
        return true
    }

    private fun updateStatus(value: String) {
        statusText = value
        val callback = listener
        if (callback != null) {
            mainHandler.post { callback(value) }
        }
    }
}

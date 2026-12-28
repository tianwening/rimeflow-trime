/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class RimeFlowActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var serverUrlInput: EditText
    private lateinit var deviceNameInput: EditText
    private lateinit var inviteIdInput: EditText
    private lateinit var inviteSecretInput: EditText
    private lateinit var invitePayloadInput: EditText
    private lateinit var output: TextView
    private lateinit var statusView: TextView
    private lateinit var deviceInfo: TextView
    private lateinit var enableSwitch: Switch
    private lateinit var autoWriteSwitch: Switch
    private lateinit var sendSwitch: Switch
    private var pendingRequests = JSONArray()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RimeFlowStore.init(applicationContext)
        RimeFlowSyncManager.init(applicationContext)

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(48), dp(20), dp(32))
            }
        val scroll =
            ScrollView(this).apply {
                addView(root)
                setBackgroundColor(0xFFFFFFFF.toInt())
            }
        setContentView(scroll)

        root.addView(title("RimeFlow 流韵同步"))
        statusView = body("同步状态：未连接")
        root.addView(statusView)
        deviceInfo = body("")
        root.addView(deviceInfo)

        root.addView(section("服务器与设备"))
        serverUrlInput = input("服务器地址", RimeFlowStore.serverUrl)
        root.addView(serverUrlInput)
        deviceNameInput = input("设备名称", RimeFlowStore.deviceName.ifBlank { "Android 设备" })
        root.addView(deviceNameInput)
        root.addView(
            button("初始化并注册本机设备") {
                runTask {
                    val identity =
                        RimeFlowPairing.initDevice(
                            serverUrlInput.text.toString().trim(),
                            deviceNameInput.text.toString().trim(),
                        )
                    "注册成功，设备 ID：${identity.getString("device_id")}"
                }
            },
        )

        root.addView(section("配对：邀请方"))
        root.addView(
            button("创建一次性配对邀请") {
                runTask {
                    val invite = RimeFlowPairing.createInvite()
                    inviteIdInput.setText(invite.getString("invite_id"))
                    inviteSecretInput.setText(invite.getString("invite_secret"))
                    invitePayloadInput.setText(invite.getString("invite_payload"))
                    "配对邀请已创建（10 分钟内有效）\n" +
                        "invite_id: ${invite.getString("invite_id")}\n" +
                        "invite_secret: ${invite.getString("invite_secret")}\n" +
                        "invite_payload 已填入下方输入框，请交给另一台设备。"
                }
            },
        )
        root.addView(
            button("查询待确认请求") {
                runTask {
                    val inviteId = inviteIdInput.text.toString().trim().ifBlank { RimeFlowStore.lastInviteId }
                    val requests = RimeFlowPairing.listPendingRequests(inviteId)
                    pendingRequests = requests
                    if (requests.length() == 0) {
                        "暂无待确认的配对请求"
                    } else {
                        val builder = StringBuilder("待确认请求：\n")
                        for (index in 0 until requests.length()) {
                            val request = requests.getJSONObject(index)
                            builder
                                .append("${request.getString("display_name")} (${request.getString("platform")}) ")
                                .append(request.getString("device_id"))
                                .append(" request_id=")
                                .append(request.getString("request_id"))
                                .append('\n')
                        }
                        builder.toString()
                    }
                }
            },
        )
        root.addView(
            button("确认首个待确认请求") {
                runTask {
                    val inviteId = inviteIdInput.text.toString().trim().ifBlank { RimeFlowStore.lastInviteId }
                    if (pendingRequests.length() == 0) {
                        val requests = RimeFlowPairing.listPendingRequests(inviteId)
                        pendingRequests = requests
                    }
                    if (pendingRequests.length() == 0) {
                        throw RimeFlowApiException("没有待确认的请求")
                    }
                    val request = pendingRequests.getJSONObject(0)
                    val result =
                        RimeFlowPairing.confirmRequest(
                            inviteId,
                            request.getString("request_id"),
                            request.getString("join_payload"),
                        )
                    pendingRequests = JSONArray()
                    "已确认设备 ${request.getString("device_id")}：${result.optString("status")}"
                }
            },
        )

        root.addView(section("配对：加入方"))
        inviteIdInput = input("invite_id", "")
        root.addView(inviteIdInput)
        inviteSecretInput = input("invite_secret", "")
        root.addView(inviteSecretInput)
        invitePayloadInput =
            input("invite_payload（JSON）", "").apply {
                isSingleLine = false
                minLines = 3
            }
        root.addView(invitePayloadInput)
        root.addView(
            button("提交加入请求") {
                runTask {
                    val joined =
                        RimeFlowPairing.acceptInvite(
                            serverUrlInput.text.toString().trim(),
                            inviteIdInput.text.toString().trim(),
                            inviteSecretInput.text.toString().trim(),
                            invitePayloadInput.text.toString().trim(),
                            deviceNameInput.text.toString().trim(),
                        )
                    "已提交加入请求，等待邀请方确认（request_id=${joined.getString("request_id")}）"
                }
            },
        )
        root.addView(
            button("查询配对结果") {
                scope.launch {
                    output.text = "处理中…"
                    try {
                        val result = withContext(Dispatchers.IO) { RimeFlowPairing.pollJoinResult() }
                        if (result.optString("status") == "confirmed" && result.optBoolean("token_delivered", true)) {
                            enableSwitch.isChecked = true
                            RimeFlowStore.enabled = true
                            RimeFlowSyncManager.restart()
                            output.text =
                                "配对成功，已加入设备组 ${result.optString("group_id")}，设备数 ${result.optInt("device_count")}"
                        } else {
                            output.text = "当前状态：${result.optString("status")}"
                        }
                        refreshDeviceInfo()
                    } catch (error: Exception) {
                        output.text = "操作失败：${error.message ?: error.javaClass.simpleName}"
                    }
                }
            },
        )

        root.addView(section("同步设置"))
        enableSwitch =
            Switch(this).apply {
                text = "启用 RimeFlow 同步"
                isChecked = RimeFlowStore.enabled
                setOnCheckedChangeListener { _, checked ->
                    RimeFlowStore.enabled = checked
                    if (checked) RimeFlowSyncManager.restart() else RimeFlowSyncManager.stop()
                }
            }
        root.addView(enableSwitch)
        autoWriteSwitch =
            Switch(this).apply {
                text = "自动写入系统剪贴板"
                isChecked = RimeFlowStore.autoWrite
                setOnCheckedChangeListener { _, checked -> RimeFlowStore.autoWrite = checked }
            }
        root.addView(autoWriteSwitch)
        sendSwitch =
            Switch(this).apply {
                text = "同步本机剪贴板到其他设备"
                isChecked = RimeFlowStore.syncClipboard
                setOnCheckedChangeListener { _, checked -> RimeFlowStore.syncClipboard = checked }
            }
        root.addView(sendSwitch)
        root.addView(
            button("发送测试剪贴板文本") {
                val text = "RimeFlow 测试 ${System.currentTimeMillis()}"
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("RimeFlow", text))
                RimeFlowSyncManager.onLocalClipboard(text)
                output.text = "已写入系统剪贴板并触发同步：$text"
            },
        )

        output = body("")
        root.addView(output)
        output.setTextIsSelectable(true)

        applyDeepLink()
        refreshDeviceInfo()
    }

    override fun onResume() {
        super.onResume()
        RimeFlowSyncManager.setStatusListener { text ->
            statusView.text = "同步状态：$text"
            refreshDeviceInfo()
        }
    }

    override fun onPause() {
        RimeFlowSyncManager.setStatusListener(null)
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun applyDeepLink() {
        val data = intent?.data
        val inviteId = intent?.getStringExtra("invite_id") ?: data?.getQueryParameter("invite_id")
        val inviteSecret = intent?.getStringExtra("invite_secret") ?: data?.getQueryParameter("invite_secret")
        val invitePayload = intent?.getStringExtra("invite_payload") ?: data?.getQueryParameter("invite_payload")
        if (!inviteId.isNullOrEmpty()) inviteIdInput.setText(inviteId)
        if (!inviteSecret.isNullOrEmpty()) inviteSecretInput.setText(inviteSecret)
        if (!invitePayload.isNullOrEmpty()) invitePayloadInput.setText(invitePayload)
        val server = intent?.getStringExtra("server_url") ?: data?.getQueryParameter("server_url")
        if (!server.isNullOrEmpty()) serverUrlInput.setText(server)
    }

    private fun refreshDeviceInfo() {
        val deviceId = RimeFlowStore.deviceId.ifBlank { "（未初始化）" }
        val groupId = RimeFlowStore.groupId.ifBlank { "（未加入设备组）" }
        val peers =
            try {
                JSONArray(RimeFlowStore.peersJson).length()
            } catch (_: Exception) {
                0
            }
        deviceInfo.text =
            "设备 ID：$deviceId\n设备组：$groupId\n设备列表：$peers 台\n服务器：${RimeFlowStore.serverUrl}"
    }

    private fun runTask(block: suspend () -> String) {
        scope.launch {
            output.text = "处理中…"
            try {
                val message = withContext(Dispatchers.IO) { block() }
                output.text = message
                refreshDeviceInfo()
            } catch (error: Exception) {
                output.text = "操作失败：${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    private fun title(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(12))
        }

    private fun section(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(20), 0, dp(6))
        }

    private fun body(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 14f
            setPadding(0, dp(4), 0, dp(8))
        }

    private fun input(hintText: String, initial: String): EditText =
        EditText(this).apply {
            hint = hintText
            setText(initial)
            textSize = 14f
            layoutParams =
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
        }

    private fun button(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            setOnClickListener { onClick() }
            layoutParams =
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.osfans.trime.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class RimeFlowActivity : ComponentActivity() {
    private var joining = false
    private val scanner = registerForActivityResult(ScanContract()) { result ->
        result.contents?.let { reviewInvitation(it) }
    }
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

        root.addView(title("RimeFlow 行云笺同步"))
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

        root.addView(
            button("扫码添加电脑") {
                if (!joining) {
                    scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("扫描电脑上显示的 RimeFlow 配对码").setBeepEnabled(false))
                }
            },
        )
        root.addView(section("配对：邀请方"))
        root.addView(
            button("创建一次性配对邀请") {
                runTask {
                    val invite = RimeFlowPairing.createInvite()
                    withContext(Dispatchers.Main) {
                        inviteIdInput.setText(invite.getString("invite_id"))
                        inviteSecretInput.setText(invite.getString("invite_secret"))
                        invitePayloadInput.setText(invite.getString("invite_payload"))
                    }
                    "一次性邀请已创建（10 分钟内有效）"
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
            button("选择要允许的设备") {
                val inviteId = RimeFlowStore.lastInviteId
                val requests = pendingRequests
                if (requests.length() == 0) {
                    output.text = "请先查询待确认请求"
                } else {
                    val labels = Array(requests.length()) { i ->
                        val payload = JSONObject(requests.getJSONObject(i).getString("join_payload"))
                        payload.getString("joiner_display_name") + "\n" + payload.getString("joiner_ed25519_public_key")
                    }
                    AlertDialog.Builder(this).setTitle("核对手机上的公钥后选择设备")
                        .setItems(labels) { _, i ->
                            val selected = requests.getJSONObject(i)
                            runTask {
                                RimeFlowPairing.confirmRequest(inviteId, selected.getString("request_id"), selected.getString("join_payload"))
                                withContext(Dispatchers.Main) { pendingRequests = JSONArray() }
                                "设备已确认"
                            }
                        }.setNegativeButton("取消", null).show()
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
                            RimeFlowSyncManager.syncSettingsChanged()
                            output.text =
                                "配对成功，已加入设备组 ${result.optString("group_id")}，设备数 ${result.optInt("device_count")}。剪贴板同步默认关闭，请手动开启。"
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
                text = "允许 RimeFlow 后台连接同步服务"
                isChecked = RimeFlowStore.enabled
                setOnCheckedChangeListener { _, checked ->
                    RimeFlowStore.enabled = checked
                    RimeFlowSyncManager.syncSettingsChanged()
                }
            }
        root.addView(enableSwitch)
        autoWriteSwitch =
            Switch(this).apply {
                text = "自动写入系统剪贴板"
                isChecked = RimeFlowStore.autoWrite
                isEnabled = RimeFlowStore.syncClipboard
                setOnCheckedChangeListener { _, checked ->
                    if (!RimeFlowStore.syncClipboard) {
                        if (checked) isChecked = false
                        return@setOnCheckedChangeListener
                    }
                    val result = RimeFlowCore.setOptions(true, checked)
                    if (!result.optBoolean("ok")) {
                        isChecked = RimeFlowStore.autoWrite
                    }
                }
            }
        root.addView(autoWriteSwitch)
        sendSwitch =
            Switch(this).apply {
                text = "同步本机剪贴板到其他设备"
                isChecked = RimeFlowStore.syncClipboard
                setOnCheckedChangeListener { _, checked ->
                    val result =
                        if (checked) {
                            RimeFlowCore.setOptions(true, RimeFlowStore.autoWrite)
                        } else {
                            RimeFlowCore.setOptions(false, false)
                        }
                    if (!result.optBoolean("ok")) {
                        isChecked = RimeFlowStore.syncClipboard
                        return@setOnCheckedChangeListener
                    }
                    autoWriteSwitch.isEnabled = checked
                    autoWriteSwitch.isChecked = checked && RimeFlowStore.autoWrite
                    if (checked && !RimeFlowStore.enabled) {
                        RimeFlowStore.enabled = true
                        enableSwitch.isChecked = true
                    } else {
                        RimeFlowSyncManager.syncSettingsChanged()
                    }
                }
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

    private fun reviewInvitation(raw: String) {
        val uri = Uri.parse(raw)
        val server = uri.getQueryParameterSafely("server_url") ?: ""
        val origin = Uri.parse(server)
        val payloadText = uri.getQueryParameterSafely("invite_payload") ?: ""
        val id = uri.getQueryParameterSafely("invite_id") ?: ""
        val secret = uri.getQueryParameterSafely("invite_secret") ?: ""
        val payload = runCatching { JSONObject(payloadText) }.getOrNull()
        val isLocalDebugHttp =
            BuildConfig.DEBUG &&
                origin.scheme == "http" &&
                origin.host in setOf("10.0.2.2", "127.0.0.1", "localhost")
        val schemeOk = origin.scheme == "https" || isLocalDebugHttp
        if (raw.length > 10000 || uri.scheme != "rimeflow" || uri.authority != "pair" ||
            !schemeOk || origin.host.isNullOrEmpty() || origin.userInfo != null ||
            origin.query != null || origin.fragment != null || origin.path.orEmpty().trim('/').isNotEmpty() ||
            id.isBlank() || secret.isBlank() || payload == null || payload.optString("invite_id") != id ||
            payload.optLong("expires_at_unix_ms") <= System.currentTimeMillis()
        ) {
            output.text = "二维码无效或已过期，请在电脑上重新创建邀请"
            return
        }
        if (RimeFlowStore.token.isNotBlank() && RimeFlowStore.serverUrl.trimEnd('/') != server.trimEnd('/')) {
            output.text = "此设备已关联其他服务器"
            return
        }
        AlertDialog.Builder(this).setTitle("加入这台电脑的设备组？")
            .setMessage(payload.optString("inviter_display_name") + "\n" + server)
            .setNegativeButton("取消", null)
            .setPositiveButton("申请加入") { _, _ ->
                if (joining) return@setPositiveButton
                joining = true
                val name = deviceNameInput.text.toString().trim()
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { RimeFlowPairing.acceptInvite(server, id, secret, payloadText, name) }
                        val publicKey = RimeFlowCore.exportState().getJSONObject("state").getJSONObject("identity").getString("ed25519_public_key")
                        output.text = "请在电脑上核对本机公钥，再点允许：\n" + publicKey
                        while (System.currentTimeMillis() < payload.optLong("expires_at_unix_ms")) {
                            delay(1500)
                            val result = withContext(Dispatchers.IO) { RimeFlowPairing.pollJoinResult() }
                            when (result.optString("status")) {
                                "pending" -> continue

                                "confirmed" -> {
                                    if (!result.optBoolean("token_delivered", true)) break
                                    RimeFlowSyncManager.syncSettingsChanged()
                                    refreshDeviceInfo()
                                    output.text = "配对成功。剪贴板同步默认关闭，请手动开启。"
                                    return@launch
                                }

                                else -> break
                            }
                        }
                        output.text = "邀请已结束，请重新扫码"
                    } catch (_: Exception) {
                        output.text = "配对中断，请检查连接并查询配对结果"
                    } finally {
                        joining = false
                    }
                }
            }.show()
    }

    private fun Uri.getQueryParameterSafely(key: String): String? = if (isHierarchical) getQueryParameter(key) else null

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

    private fun title(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 22f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(12))
    }

    private fun section(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 17f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(20), 0, dp(6))
    }

    private fun body(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun input(hintText: String, initial: String): EditText = EditText(this).apply {
        hint = hintText
        setText(initial)
        textSize = 14f
        layoutParams =
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
    }

    private fun button(text: String, onClick: () -> Unit): Button = Button(this).apply {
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

/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class RimeFlowApiException(message: String) : Exception(message)

data class RimeFlowHttpResult(val status: Int, val body: String) {
    fun errorCode(): String = try {
        JSONObject(body).optString("error").ifBlank { "request_failed" }
    } catch (_: Exception) {
        "request_failed"
    }
}

/**
 * Executes the transport-neutral [HttpRequest] JSON produced by the Rust sync
 * core. All URLs, headers, bodies, retries and state transitions are decided
 * by the core; this object only performs the network I/O.
 */
object RimeFlowHttp {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val baseClient: OkHttpClient =
        OkHttpClient
            .Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .build()

    private val httpClient: OkHttpClient =
        baseClient
            .newBuilder()
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

    fun newWebSocketClient(): OkHttpClient = baseClient
        .newBuilder()
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    fun execute(request: JSONObject): RimeFlowHttpResult {
        val method = request.optString("method", "GET").ifBlank { "GET" }
        val url = request.optString("url")
        if (url.isBlank()) {
            throw RimeFlowApiException("invalid_request: missing url")
        }
        val builder = Request.Builder().url(url)
        val headers = request.optJSONArray("headers") ?: JSONArray()
        for (index in 0 until headers.length()) {
            val pair = headers.optJSONArray(index) ?: continue
            if (pair.length() >= 2) {
                builder.header(pair.optString(0), pair.optString(1))
            }
        }
        val bodyText = if (request.isNull("body")) null else request.optString("body")
        val requestBody =
            when {
                bodyText != null -> bodyText.toRequestBody(JSON_MEDIA_TYPE)
                method == "POST" || method == "PUT" || method == "PATCH" -> "".toRequestBody(JSON_MEDIA_TYPE)
                else -> null
            }
        builder.method(method, requestBody)
        httpClient.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string() ?: ""
            return RimeFlowHttpResult(response.code, text)
        }
    }
}

/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import android.content.SharedPreferences
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec

private class InMemorySharedPreferences(
    initial: Map<String, Any?> = emptyMap(),
) : SharedPreferences {
    private val data = LinkedHashMap<String, Any?>().apply { putAll(initial) }

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)

    override fun getString(
        key: String?,
        defValue: String?,
    ): String? = (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(
        key: String?,
        defValues: MutableSet<String>?,
    ): MutableSet<String>? = (data[key] as? MutableSet<String>) ?: defValues

    override fun getInt(
        key: String?,
        defValue: Int,
    ): Int = (data[key] as? Int) ?: defValue

    override fun getLong(
        key: String?,
        defValue: Long,
    ): Long = (data[key] as? Long) ?: defValue

    override fun getFloat(
        key: String?,
        defValue: Float,
    ): Float = (data[key] as? Float) ?: defValue

    override fun getBoolean(
        key: String?,
        defValue: Boolean,
    ): Boolean = (data[key] as? Boolean) ?: defValue

    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val updates = LinkedHashMap<String, Any?>()
        private val removals = LinkedHashSet<String>()
        private var clearRequested = false

        override fun putString(
            key: String?,
            value: String?,
        ): SharedPreferences.Editor = apply {
            if (key != null) {
                if (value == null) removals.add(key) else updates[key] = value
            }
        }

        override fun putStringSet(
            key: String?,
            values: MutableSet<String>?,
        ): SharedPreferences.Editor = apply {
            if (key != null) {
                if (values == null) removals.add(key) else updates[key] = values
            }
        }

        override fun putInt(
            key: String?,
            value: Int,
        ): SharedPreferences.Editor = apply { if (key != null) updates[key] = value }

        override fun putLong(
            key: String?,
            value: Long,
        ): SharedPreferences.Editor = apply { if (key != null) updates[key] = value }

        override fun putFloat(
            key: String?,
            value: Float,
        ): SharedPreferences.Editor = apply { if (key != null) updates[key] = value }

        override fun putBoolean(
            key: String?,
            value: Boolean,
        ): SharedPreferences.Editor = apply { if (key != null) updates[key] = value }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) {
                removals.add(key)
                updates.remove(key)
            }
        }

        override fun clear(): SharedPreferences.Editor = apply { clearRequested = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearRequested) {
                data.clear()
            }
            for (key in removals) {
                data.remove(key)
            }
            data.putAll(updates)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

class RimeFlowStoreTest :
    StringSpec({
        fun testCipher(): AesGcmSecretCipher {
            val keyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val key = SecretKeySpec(keyBytes, "AES")
            return AesGcmSecretCipher(keyProvider = { key }, callerProvidedIv = true)
        }

        "RimeFlowBase64 round-trips arbitrary byte lengths" {
            for (length in listOf(0, 1, 2, 3, 4, 15, 32, 65)) {
                val original = ByteArray(length) { index -> (index * 31 + 7).toByte() }
                val encoded = RimeFlowBase64.encode(original)
                RimeFlowBase64.decode(encoded) shouldBe original
            }
            RimeFlowBase64.decode("not-valid-b64!").shouldBeNull()
            RimeFlowBase64.decode("abc").shouldBeNull()
        }

        "RimeFlowStore defaults clipboard sync to off" {
            val plainPrefs = InMemorySharedPreferences()
            val secretPrefs = InMemorySharedPreferences()
            RimeFlowStore.initForTest(plainPrefs, secretPrefs, testCipher())

            RimeFlowStore.enabled shouldBe false
            RimeFlowStore.syncClipboard shouldBe false
            RimeFlowStore.autoWrite shouldBe false
        }

        "AesGcmSecretCipher encrypts with random IV, binds key AAD, and rejects tampering" {
            val cipher = testCipher()
            val first = cipher.encrypt("token", "tok_secret_value")
            val second = cipher.encrypt("token", "tok_secret_value")

            first shouldStartWith "v1:"
            first shouldNotBe second
            first shouldNotContain "tok_secret_value"

            cipher.decrypt("token", first) shouldBe "tok_secret_value"
            cipher.decrypt("token", second) shouldBe "tok_secret_value"
            cipher.decrypt("identity_json", first).shouldBeNull()

            val tampered =
                first.dropLast(2) + (if (first.last() == 'A') "BA" else "AA")
            cipher.decrypt("token", tampered).shouldBeNull()
            cipher.decrypt("token", "plaintext_without_prefix").shouldBeNull()
        }

        "RimeFlowStore encrypts sensitive values in secretPrefs and leaves plainPrefs clean" {
            val plainPrefs = InMemorySharedPreferences()
            val secretPrefs = InMemorySharedPreferences()
            RimeFlowStore.initForTest(plainPrefs, secretPrefs, testCipher())

            RimeFlowStore.token = "tok_test_12345"
            RimeFlowStore.identityJson = """{"device_id":"dev_1","ed25519_private_key":"priv_abc"}"""
            RimeFlowStore.joinSecret = "join_sec_999"
            RimeFlowStore.joinAttemptJson = """{"request_id":"req_1","request_secret":"sec_1"}"""

            RimeFlowStore.token shouldBe "tok_test_12345"
            RimeFlowStore.identityJson shouldBe """{"device_id":"dev_1","ed25519_private_key":"priv_abc"}"""
            RimeFlowStore.joinSecret shouldBe "join_sec_999"
            RimeFlowStore.joinAttemptJson shouldBe """{"request_id":"req_1","request_secret":"sec_1"}"""

            plainPrefs.contains("token") shouldBe false
            plainPrefs.contains("identity_json") shouldBe false
            plainPrefs.contains("join_secret") shouldBe false
            plainPrefs.contains("join_attempt_json") shouldBe false

            val rawToken = secretPrefs.getString("token", "")!!
            rawToken shouldStartWith "v1:"
            rawToken shouldNotContain "tok_test_12345"

            val rawIdentity = secretPrefs.getString("identity_json", "")!!
            rawIdentity shouldStartWith "v1:"
            rawIdentity shouldNotContain "priv_abc"

            RimeFlowStore.clearJoinState()
            RimeFlowStore.joinSecret shouldBe ""
            RimeFlowStore.joinAttemptJson shouldBe ""
            secretPrefs.contains("join_secret") shouldBe false
            secretPrefs.contains("join_attempt_json") shouldBe false
        }

        "RimeFlowStore migrates legacy plaintext secrets and removes them from plainPrefs" {
            val legacyState = """{"server_url":"https://sync.example.com","token":"tok_legacy","group_id":"grp_1"}"""
            val plainPrefs =
                InMemorySharedPreferences(
                    mapOf(
                        "server_url" to "https://sync.example.com",
                        "client_state_json" to legacyState,
                        "token" to "tok_legacy",
                        "identity_json" to """{"ed25519_private_key":"legacy_priv"}""",
                        "join_secret" to "legacy_join_sec",
                    ),
                )
            val secretPrefs = InMemorySharedPreferences()
            RimeFlowStore.initForTest(plainPrefs, secretPrefs, testCipher())

            plainPrefs.contains("client_state_json") shouldBe false
            plainPrefs.contains("token") shouldBe false
            plainPrefs.contains("identity_json") shouldBe false
            plainPrefs.contains("join_secret") shouldBe false
            plainPrefs.getString("server_url", "") shouldBe "https://sync.example.com"

            RimeFlowStore.loadClientStateJson() shouldBe legacyState
            RimeFlowStore.token shouldBe "tok_legacy"
            RimeFlowStore.identityJson shouldBe """{"ed25519_private_key":"legacy_priv"}"""
            RimeFlowStore.joinSecret shouldBe "legacy_join_sec"

            secretPrefs.getString("client_state_json", "")!! shouldStartWith "v1:"
            secretPrefs.getString("client_state_json", "")!! shouldNotContain "tok_legacy"
        }

        "RimeFlowStore resolves peer display names from explicit value, peersJson, and device ID" {
            val plainPrefs = InMemorySharedPreferences()
            val secretPrefs = InMemorySharedPreferences()
            RimeFlowStore.initForTest(plainPrefs, secretPrefs, testCipher())

            RimeFlowStore.peersJson =
                """[{"device_id":"dev_mac","display_name":"MacBook Pro"},{"device_id":"dev_win","display_name":""}]"""

            RimeFlowStore.resolvePeerDisplayName("dev_mac", "") shouldBe "MacBook Pro"
            RimeFlowStore.resolvePeerDisplayName("dev_mac", "dev_mac") shouldBe "MacBook Pro"
            RimeFlowStore.resolvePeerDisplayName("dev_mac", "Old Mac") shouldBe "MacBook Pro"
            RimeFlowStore.resolvePeerDisplayName("dev_win", "Windows PC") shouldBe "Windows PC"
            RimeFlowStore.resolvePeerDisplayName("dev_win", "") shouldBe "dev_win"
            RimeFlowStore.resolvePeerDisplayName("dev_unknown", "Linux Box") shouldBe "Linux Box"
            RimeFlowStore.resolvePeerDisplayName("dev_unknown", "") shouldBe "dev_unknown"

            RimeFlowStore.peersJson = "not-json"
            RimeFlowStore.resolvePeerDisplayName("dev_mac", "Fallback Mac") shouldBe "Fallback Mac"
            RimeFlowStore.resolvePeerDisplayName("dev_mac", "") shouldBe "dev_mac"
        }

        "RimeFlowStore tracks remote clipboard source metadata without storing plaintext or touching secretPrefs" {
            val plainPrefs = InMemorySharedPreferences()
            val secretPrefs = InMemorySharedPreferences()
            RimeFlowStore.initForTest(plainPrefs, secretPrefs, testCipher())

            RimeFlowStore.peersJson =
                """[{"device_id":"dev_mac","display_name":"Jerry Mac"}]"""

            RimeFlowStore.recordClipboardSource(10, "dev_mac", "Old Name", 1_000L)
            RimeFlowStore.recordClipboardSource(11, "dev_cli", "", 2_000L)

            RimeFlowStore.getClipboardSource(10) shouldBe RimeFlowClipboardSource("dev_mac", "Jerry Mac")
            RimeFlowStore.getClipboardSourceDisplay(10) shouldBe "Jerry Mac"
            RimeFlowStore.getClipboardSourceDisplay(11) shouldBe "dev_cli"
            RimeFlowStore.getClipboardSourceDisplay(99).shouldBeNull()

            secretPrefs.contains("clipboard_sources_json") shouldBe false

            RimeFlowStore.peersJson =
                """[{"device_id":"dev_mac","display_name":"Jerry Mac Renamed"}]"""
            RimeFlowStore.getClipboardSourceDisplay(10) shouldBe "Jerry Mac Renamed"

            RimeFlowStore.removeClipboardSource(10)
            RimeFlowStore.getClipboardSourceDisplay(10).shouldBeNull()
            RimeFlowStore.getClipboardSourceDisplay(11) shouldBe "dev_cli"

            RimeFlowStore.clearClipboardSources()
            RimeFlowStore.getClipboardSourceDisplay(11).shouldBeNull()
        }

        "RimeFlowStore caps clipboard source metadata to the newest 200 entries" {
            val plainPrefs = InMemorySharedPreferences()
            val secretPrefs = InMemorySharedPreferences()
            RimeFlowStore.initForTest(plainPrefs, secretPrefs, testCipher())

            for (id in 1..205) {
                RimeFlowStore.recordClipboardSource(id, "dev_$id", "Peer $id", id.toLong())
            }

            RimeFlowStore.getClipboardSourceDisplay(1).shouldBeNull()
            RimeFlowStore.getClipboardSourceDisplay(5).shouldBeNull()
            RimeFlowStore.getClipboardSourceDisplay(6) shouldBe "Peer 6"
            RimeFlowStore.getClipboardSourceDisplay(205) shouldBe "Peer 205"
        }
    })

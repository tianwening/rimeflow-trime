/*
 * SPDX-FileCopyrightText: 2026 RimeFlow contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.rimeflow

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.KeyPairGeneratorSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.security.auth.x500.X500Principal

internal interface RimeFlowSecretCipher {
    fun encrypt(
        keyName: String,
        plaintext: String,
    ): String

    fun decrypt(
        keyName: String,
        encoded: String,
    ): String?
}

internal class AesGcmSecretCipher(
    private val keyProvider: () -> SecretKey,
    private val callerProvidedIv: Boolean = false,
) : RimeFlowSecretCipher {
    override fun encrypt(
        keyName: String,
        plaintext: String,
    ): String {
        if (plaintext.isEmpty()) {
            return ""
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val key = keyProvider()
        val iv: ByteArray
        if (callerProvidedIv) {
            iv = ByteArray(GCM_IV_BYTES)
            secureRandom.nextBytes(iv)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        } else {
            cipher.init(Cipher.ENCRYPT_MODE, key)
            iv = cipher.iv
            check(iv != null && iv.size == GCM_IV_BYTES) { "unexpected GCM IV length" }
        }
        cipher.updateAAD(aad(keyName))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return VERSION_PREFIX + RimeFlowBase64.encode(combined)
    }

    override fun decrypt(
        keyName: String,
        encoded: String,
    ): String? {
        if (encoded.isEmpty()) {
            return ""
        }
        if (!encoded.startsWith(VERSION_PREFIX)) {
            return null
        }
        val raw =
            RimeFlowBase64.decode(encoded.substring(VERSION_PREFIX.length))
                ?: return null
        if (raw.size <= GCM_IV_BYTES + GCM_TAG_BYTES) {
            return null
        }
        val iv = raw.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = raw.copyOfRange(GCM_IV_BYTES, raw.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad(keyName))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun aad(keyName: String): ByteArray = (AAD_PREFIX + keyName).toByteArray(Charsets.UTF_8)

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val VERSION_PREFIX = "v1:"
        private const val AAD_PREFIX = "rimeflow-store-v1:"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BYTES = 16
        private const val GCM_TAG_BITS = 128
        private val secureRandom = SecureRandom()
    }
}

internal object AndroidKeystoreSecretCipherFactory {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val AES_KEY_ALIAS = "com.osfans.trime.rimeflow.sync_store.v1"
    private const val LEGACY_RSA_KEY_ALIAS = "com.osfans.trime.rimeflow.sync_store.rsa.v1"
    private const val PREF_WRAPPED_AES_KEY = "_wrapped_aes_key_v1"
    private const val RSA_TRANSFORMATION = "RSA/ECB/PKCS1Padding"

    fun create(
        context: Context,
        secretPrefs: SharedPreferences,
    ): RimeFlowSecretCipher = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        AesGcmSecretCipher(
            keyProvider = { getOrCreateAesKeyApi23() },
            callerProvidedIv = false,
        )
    } else {
        val aesKey = getOrCreateWrappedAesKeyLegacy(context, secretPrefs)
        AesGcmSecretCipher(
            keyProvider = { aesKey },
            callerProvidedIv = true,
        )
    }

    @RequiresApi(Build.VERSION_CODES.M)
    @Synchronized
    private fun getOrCreateAesKeyApi23(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(AES_KEY_ALIAS, null) as? SecretKey
        if (existing != null) {
            return existing
        }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec =
            KeyGenParameterSpec.Builder(
                AES_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    @Suppress("DEPRECATION")
    @Synchronized
    private fun getOrCreateWrappedAesKeyLegacy(
        context: Context,
        secretPrefs: SharedPreferences,
    ): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (!keyStore.containsAlias(LEGACY_RSA_KEY_ALIAS)) {
            val start = Calendar.getInstance()
            val end = Calendar.getInstance().apply { add(Calendar.YEAR, 25) }
            val spec =
                KeyPairGeneratorSpec.Builder(context.applicationContext)
                    .setAlias(LEGACY_RSA_KEY_ALIAS)
                    .setSubject(X500Principal("CN=RimeFlow Sync Store"))
                    .setSerialNumber(BigInteger.ONE)
                    .setStartDate(start.time)
                    .setEndDate(end.time)
                    .build()
            val pairGen = KeyPairGenerator.getInstance("RSA", ANDROID_KEYSTORE)
            pairGen.initialize(spec)
            pairGen.generateKeyPair()
        }
        val entry = keyStore.getEntry(LEGACY_RSA_KEY_ALIAS, null) as KeyStore.PrivateKeyEntry
        val wrappedEncoded = secretPrefs.getString(PREF_WRAPPED_AES_KEY, "") ?: ""
        if (wrappedEncoded.isNotEmpty()) {
            val wrappedBytes = RimeFlowBase64.decode(wrappedEncoded)
            if (wrappedBytes != null) {
                val unwrap = Cipher.getInstance(RSA_TRANSFORMATION)
                unwrap.init(Cipher.DECRYPT_MODE, entry.privateKey)
                val rawKey = unwrap.doFinal(wrappedBytes)
                if (rawKey.size == 32) {
                    return SecretKeySpec(rawKey, "AES")
                }
            }
        }
        val rawKey = ByteArray(32)
        SecureRandom().nextBytes(rawKey)
        val wrap = Cipher.getInstance(RSA_TRANSFORMATION)
        wrap.init(Cipher.ENCRYPT_MODE, entry.certificate.publicKey)
        val wrappedBytes = wrap.doFinal(rawKey)
        secretPrefs.edit().putString(PREF_WRAPPED_AES_KEY, RimeFlowBase64.encode(wrappedBytes)).commit()
        return SecretKeySpec(rawKey, "AES")
    }
}

/**
 * Pure-Kotlin standard Base64 encoder/decoder so encryption works identically
 * across Android API 21+ and plain JVM unit tests without android.util.Base64.
 */
internal object RimeFlowBase64 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val decodeTable =
        IntArray(128) { -1 }.apply {
            for (index in ALPHABET.indices) {
                this[ALPHABET[index].code] = index
            }
        }

    fun encode(input: ByteArray): String {
        if (input.isEmpty()) {
            return ""
        }
        val out = StringBuilder(((input.size + 2) / 3) * 4)
        var index = 0
        while (index < input.size) {
            val b0 = input[index].toInt() and 0xFF
            val b1 = if (index + 1 < input.size) input[index + 1].toInt() and 0xFF else 0
            val b2 = if (index + 2 < input.size) input[index + 2].toInt() and 0xFF else 0
            val remaining = input.size - index
            out.append(ALPHABET[b0 ushr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            out.append(if (remaining > 1) ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
            out.append(if (remaining > 2) ALPHABET[b2 and 0x3F] else '=')
            index += 3
        }
        return out.toString()
    }

    fun decode(input: String): ByteArray? {
        if (input.isEmpty()) {
            return ByteArray(0)
        }
        if (input.length % 4 != 0) {
            return null
        }
        val padding =
            when {
                input.endsWith("==") -> 2
                input.endsWith("=") -> 1
                else -> 0
            }
        val outLen = (input.length / 4) * 3 - padding
        if (outLen < 0) {
            return null
        }
        val out = ByteArray(outLen)
        var outPos = 0
        var index = 0
        while (index < input.length) {
            val c0 = decodeChar(input[index])
            val c1 = decodeChar(input[index + 1])
            val ch2 = input[index + 2]
            val ch3 = input[index + 3]
            val c2 = if (ch2 == '=') 0 else decodeChar(ch2)
            val c3 = if (ch3 == '=') 0 else decodeChar(ch3)
            if (c0 < 0 || c1 < 0 || c2 < 0 || c3 < 0) {
                return null
            }
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            if (outPos < outLen) out[outPos++] = ((triple ushr 16) and 0xFF).toByte()
            if (outPos < outLen) out[outPos++] = ((triple ushr 8) and 0xFF).toByte()
            if (outPos < outLen) out[outPos++] = (triple and 0xFF).toByte()
            index += 4
        }
        return out
    }

    private fun decodeChar(ch: Char): Int {
        val code = ch.code
        return if (code < decodeTable.size) decodeTable[code] else -1
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Runs [first]; if the stored key is permanently invalidated/unrecoverable,
 * runs [recover] (delete the broken alias) and retries exactly once via [second].
 */
internal fun <T> retryOnceAfterInvalidKey(
    first: () -> T,
    recover: () -> Unit,
    second: () -> T,
): T = try {
    first()
} catch (error: InvalidKeyException) {
    recover()
    second()
} catch (error: UnrecoverableKeyException) {
    recover()
    second()
}

interface ApiKeyStore {
    fun hasStoredKey(): Boolean = false
    fun read(): String
    fun write(value: String)
}

/** Only ciphertext/IV are stored in preferences; the AES key never leaves Android Keystore. */
class KeystoreApiKeyStore(context: Context) : ApiKeyStore {
    private val prefs = context.getSharedPreferences("lexiforge_secrets", Context.MODE_PRIVATE)

    @Synchronized
    override fun hasStoredKey(): Boolean = !prefs.getString("api_key_ciphertext", null).isNullOrBlank()

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "Saved API key is unavailable; please enter it again." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
        }.generateKey()
    }

    /**
     * Deletes the stored key alias. Returns false — and logs — when the
     * delete itself fails, so the self-heal can tell "alias unrecoverable"
     * apart from "key unreadable" instead of silently retrying against the
     * same broken alias (SW-j6: the old bare runCatching swallowed this).
     */
    private fun deleteAlias(): Boolean = runCatching {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
    }.onFailure { error ->
        Log.w("KeystoreApiKeyStore", "Could not delete broken alias $ALIAS; self-heal cannot proceed", error)
    }.isSuccess

    private fun encryptCipher(): Cipher = retryOnceAfterInvalidKey(
        first = { Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(true)) } },
        recover = {
            check(deleteAlias()) { "Saved API key could not be removed from the keystore; the stored key remains unreadable." }
        },
        second = { Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(true)) } },
    )

    private fun decryptCipher(iv: ByteArray): Cipher = retryOnceAfterInvalidKey(
        first = {
            Cipher.getInstance("AES/GCM/NoPadding")
                .apply { init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, iv)) }
        },
        recover = {
            check(deleteAlias()) { "Saved API key could not be removed from the keystore; the stored key remains unreadable." }
        },
        second = {
            // Fresh key: init succeeds; old ciphertext then fails authentication in
            // doFinal, which callers surface as "re-enter your key" — but the alias
            // is healed so saving the new key works (previously a permanent dead end).
            Cipher.getInstance("AES/GCM/NoPadding")
                .apply { init(Cipher.DECRYPT_MODE, key(true), GCMParameterSpec(128, iv)) }
        },
    )

    @Synchronized
    override fun read(): String {
        val encoded = prefs.getString("api_key_ciphertext", null) ?: return ""
        val parts = encoded.split(':', limit = 2)
        check(parts.size == 2) { "Invalid encrypted API key" }
        val cipher = decryptCipher(Base64.getDecoder().decode(parts[0]))
        return cipher.doFinal(Base64.getDecoder().decode(parts[1])).toString(Charsets.UTF_8)
    }

    @Synchronized
    override fun write(value: String) {
        val edit = prefs.edit()
        if (value.isBlank()) {
            edit.remove("api_key_ciphertext")
        } else {
            val cipher = encryptCipher()
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val encoder = Base64.getEncoder()
            edit.putString("api_key_ciphertext", "${encoder.encodeToString(cipher.iv)}:${encoder.encodeToString(encrypted)}")
        }
        // P9: apply(), not commit() — write() runs on Main via save()
        // (SettingsSheet Apply). The ciphertext is in the in-memory map
        // synchronously, so a read() right after write() sees it; only
        // the disk flush is async. A failed flush is logged by the
        // framework instead of throwing here.
        edit.apply()
    }

    private companion object {
        const val ALIAS = "lexiforge.cloud-api-key.v1"
    }
}

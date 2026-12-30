//
// Aster fork: IMAP credentials storage.
//
// The password is sealed with an AES-256-GCM key that never leaves the
// Android Keystore. The account description (hosts, ports, folders) is stored
// as plain JSON next to it and contains nothing secret.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.imap

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * One account is supported per install for now (the original app is
 * single-account too). Stored under the "imap_account" slot.
 */
class ImapCredentialsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("imap_account", Context.MODE_PRIVATE)

    private fun keystore(): KeyStore =
        KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun key(): SecretKey {
        val ks = keystore()
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return generator.generateKey()
    }

    fun save(account: ImapAccount, password: String) {
        prefs.edit()
            .putString(KEY_ACCOUNT, encode_account(account))
            .putString(KEY_PASSWORD_IV, null)
            .putString(KEY_PASSWORD, null)
            .apply()
        seal_password(password)
    }

    fun load_account(): ImapAccount? = prefs.getString(KEY_ACCOUNT, null)?.let(::decode_account)

    fun load_password(): String? = unseal_password()

    fun clear() {
        prefs.edit().clear().apply()
        runCatching { keystore().deleteEntry(ALIAS) }
    }

    private fun seal_password(password: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ciphertext = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(KEY_PASSWORD, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .putString(KEY_PASSWORD_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun unseal_password(): String? {
        val data = prefs.getString(KEY_PASSWORD, null) ?: return null
        val iv = prefs.getString(KEY_PASSWORD_IV, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
            )
            val plain = cipher.doFinal(Base64.decode(data, Base64.NO_WRAP))
            String(plain, Charsets.UTF_8).also { plain.fill(0) }
        }.getOrNull()
    }

    private fun encode_account(account: ImapAccount): String {
        val folders = account.folders.entries.joinToString(",") { "${it.key.name}=${it.value}" }
        return listOf(
            account.email,
            account.display_name,
            account.imap_host,
            account.imap_port.toString(),
            account.imap_tls.name,
            account.smtp_host,
            account.smtp_port.toString(),
            account.smtp_tls.name,
            account.username,
            folders,
        ).joinToString("\u001f")
    }

    private fun decode_account(raw: String): ImapAccount? {
        val parts = raw.split('\u001f')
        if (parts.size != 10) return null
        return runCatching {
            ImapAccount(
                email = parts[0],
                display_name = parts[1],
                imap_host = parts[2],
                imap_port = parts[3].toInt(),
                imap_tls = TlsMode.valueOf(parts[4]),
                smtp_host = parts[5],
                smtp_port = parts[6].toInt(),
                smtp_tls = TlsMode.valueOf(parts[7]),
                username = parts[8],
                folders = parts[9]
                    .split(',')
                    .filter { it.contains('=') }
                    .associate { entry ->
                        val (role, name) = entry.split('=', limit = 2)
                        FolderRole.valueOf(role) to name
                    },
            )
        }.getOrNull()
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "aster_imap_credentials_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_ACCOUNT = "account"
        private const val KEY_PASSWORD = "password"
        private const val KEY_PASSWORD_IV = "password_iv"
    }
}

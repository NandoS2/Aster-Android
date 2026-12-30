//
// Aster fork: session bridge for IMAP-backed accounts.
//
// The original session keeps Aster access/refresh tokens and vault keys.
// IMAP accounts have none of that: the only secret is the mail password, held
// by ImapCredentialsStore in the Android Keystore. This class writes the same
// places AuthRepository/AccountStore already read from, so the rest of the app
// (routing, caches, notifications) needs no changes.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.fork

import android.content.Context
import org.astermail.android.imap.ImapAccount
import org.astermail.android.imap.ImapCredentialsStore
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.StoredAccount
import org.astermail.android.storage.TokenStore

data class ImapIdentity(
    val account_id: String,
    val email: String,
    val display_name: String,
) {
    companion object {
        fun from(account: ImapAccount): ImapIdentity = ImapIdentity(
            account_id = "imap:" + account.email.lowercase(),
            email = account.email,
            display_name = account.display_name.ifBlank { account.email },
        )
    }
}

/**
 * Placeholder tokens: IMAP has no server-issued session. They only exist so
 * `AuthRepository.is_signed_in` (which checks for a non-null access token)
 * reports the IMAP account as signed in.
 */
const val IMAP_ACCESS_TOKEN = "imap-local-session"
const val IMAP_REFRESH_TOKEN = "imap-local-session"

class ImapSession(context: Context) {
    private val app_context = context.applicationContext
    private val credentials = ImapCredentialsStore(app_context)
    private val accounts = AccountStore(app_context)
    private val session_keys = SessionKeyStore(app_context)

    fun account(): ImapAccount? = credentials.load_account()

    fun load_password(): String? = credentials.load_password()

    fun identity(): ImapIdentity? = account()?.let(ImapIdentity::from)

    fun is_signed_in(): Boolean = account() != null

    suspend fun sign_in(account: ImapAccount, password: String) {
        credentials.save(account, password)
        val identity = ImapIdentity.from(account)
        accounts.add_or_update(
            StoredAccount(
                id = identity.account_id,
                email = identity.email,
                display_name = identity.display_name,
                added_at = System.currentTimeMillis(),
            ),
        )
        accounts.set_current(identity.account_id)
        session_keys.put_user_id(identity.account_id)
        session_keys.put_user_email(identity.email)
        TokenStore(app_context).save(IMAP_ACCESS_TOKEN, IMAP_REFRESH_TOKEN)
    }

    suspend fun sign_out() {
        val id = identity()?.account_id
        credentials.clear()
        TokenStore(app_context).clear()
        session_keys.clear()
        if (id != null) accounts.remove(id)
    }
}

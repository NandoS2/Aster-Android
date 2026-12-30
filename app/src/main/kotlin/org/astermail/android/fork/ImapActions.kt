//
// Aster fork: actions on IMAP messages.
//
// Read/star map to the SEEN/FLAGGED flags; trash and spam move the message to
// the server's Trash/Junk folder.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.fork

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.astermail.android.imap.FolderRole
import org.astermail.android.imap.ImapClient
import org.astermail.android.imap.ImapIds
import javax.mail.Flags

class ImapActions(private val context: Context) {

    /**
     * Runs [block] against the IMAP client for [item_id].
     * Returns null when no IMAP account is configured, so callers can fall
     * back to the original Aster code path.
     */
    private suspend fun run(item_id: String, block: (ImapClient, FolderRole, Long) -> Unit): Result<Unit>? =
        withContext(Dispatchers.IO) {
            val session = ImapSession(context)
            val account = session.account() ?: return@withContext null
            val password = session.load_password() ?: return@withContext null
            val (role, uid) = ImapIds.parse(item_id) ?: return@withContext null
            runCatching {
                val client = ImapClient(account, password)
                try {
                    client.open()
                    block(client, role, uid)
                } finally {
                    client.close()
                }
            }
        }

    suspend fun set_read(item_id: String, is_read: Boolean): Result<Unit>? =
        run(item_id) { client, role, uid ->
            if (is_read) {
                client.set_flags(role, uid, arrayOf(Flags.Flag.SEEN), emptyArray())
            } else {
                client.set_flags(role, uid, emptyArray(), arrayOf(Flags.Flag.SEEN))
            }
        }

    suspend fun set_starred(item_id: String, is_starred: Boolean): Result<Unit>? =
        run(item_id) { client, role, uid ->
            if (is_starred) {
                client.set_flags(role, uid, arrayOf(Flags.Flag.FLAGGED), emptyArray())
            } else {
                client.set_flags(role, uid, emptyArray(), arrayOf(Flags.Flag.FLAGGED))
            }
        }

    suspend fun move_to(item_id: String, to_role: FolderRole): Result<Unit>? =
        run(item_id) { client, role, uid -> client.move(role, uid, to_role) }

    suspend fun trash(item_id: String): Result<Unit>? = move_to(item_id, FolderRole.trash)

    suspend fun mark_spam(item_id: String, is_spam: Boolean): Result<Unit>? =
        if (is_spam) move_to(item_id, FolderRole.spam) else move_to(item_id, FolderRole.inbox)
}

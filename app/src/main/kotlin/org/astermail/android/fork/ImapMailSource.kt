//
// Aster fork: IMAP-backed inbox source.
//
// `MailRepository.fetch_inbox` delegates here when the current account is an
// IMAP account. The output is the same InboxPage the UI already renders, so
// nothing above this point changes.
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
import org.astermail.android.imap.ImapAccount
import org.astermail.android.imap.ImapClient
import org.astermail.android.imap.ImapIds
import org.astermail.android.imap.ImapMapper
import org.astermail.android.imap.ImapTime
import org.astermail.android.imap.MessageHeader
import org.astermail.android.mail.InboxItem
import org.astermail.android.mail.InboxPage
import java.util.Locale

/**
 * Lists a folder from IMAP. Pages are cursor-based on UID: the cursor is the
 * smallest UID already shown, so "load more" walks backwards in time.
 */
class ImapMailSource(context: Context) {

    private val session = ImapSession(context)

    suspend fun fetch_inbox(
        account: ImapAccount,
        password: String,
        role: FolderRole,
        limit: Int,
        cursor: String?,
    ): Result<InboxPage> = withContext(Dispatchers.IO) {
        runCatching {
            val client = ImapClient(account, password)
            try {
                client.open()
                val before_uid = cursor?.toLongOrNull()
                val headers = client
                    .fetch_headers(role, since_uid = 0L, limit = (limit * 3).coerceAtLeast(60))
                    .filter { before_uid == null || it.uid < before_uid }
                    .sortedByDescending { it.date_epoch_ms }
                    .take(limit + 1)
                val has_more = headers.size > limit
                val page = headers.take(limit)
                val items = page.map { header_to_item(it, role, account.email) }
                InboxPage(
                    items = items,
                    has_more = has_more,
                    next_cursor = page.lastOrNull()?.uid?.toString(),
                    total = null,
                )
            } finally {
                client.close()
            }
        }
    }

    private fun header_to_item(header: MessageHeader, role: FolderRole, account_email: String): InboxItem {
        val sender_name = header.from_name?.ifBlank { null }
            ?: header.from?.substringBefore('@')?.replaceFirstChar { it.uppercase(Locale.ROOT) }
            ?: "(sem remetente)"
        val sender_email = header.from.orEmpty()
        val subject = header.subject ?: "(sem assunto)"
        val timestamp = ImapTime.iso(header.date_epoch_ms) ?: ""
        val raw = ImapMapper.to_mail_item(
            header = header,
            role = role,
            account_email = account_email,
            thread_key = ImapMapper.thread_key_for(header),
            thread_count = 1,
            thread_unread = 0,
        )
        return InboxItem(
            id = ImapIds.item_id(role, header.uid),
            thread_token = raw.thread_token,
            thread_message_count = 1,
            sender_name = sender_name,
            sender_email = sender_email,
            subject = subject,
            preview = header.snippet.orEmpty(),
            timestamp = timestamp,
            is_read = header.seen,
            is_starred = header.flagged,
            is_encrypted = false,
            has_attachments = header.has_attachments,
            is_trashed = role == FolderRole.trash,
            is_archived = role == FolderRole.archive,
            is_spam = role == FolderRole.spam,
            labels = listOf(role.name),
            received_on = timestamp,
            to_addresses = header.to,
            raw_item = raw,
        )
    }
}

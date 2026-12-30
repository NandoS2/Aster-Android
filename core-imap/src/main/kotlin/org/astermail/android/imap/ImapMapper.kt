//
// Aster fork: IMAP message -> core-api model mapping.
//
// The UI reads MailItem / MailItemMetadata. For IMAP accounts those fields are
// built locally from the server's envelope instead of an encrypted payload.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.imap

import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemLabel
import org.astermail.android.api.mail.MailItemMetadata
import org.astermail.android.api.mail.MailThread
import org.astermail.android.api.mail.ThreadMessageItem
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Message ids are stable across syncs: `imap:<folder-role>:<uid>` cannot be
 * reused for a different message unless UIDVALIDITY changes, which the sync
 * engine handles by resetting the folder.
 */
object ImapIds {
    fun item_id(role: FolderRole, uid: Long): String = "imap:${role.name}:$uid"

    fun parse(item_id: String): Pair<FolderRole, Long>? {
        val parts = item_id.split(':')
        if (parts.size != 3 || parts[0] != "imap") return null
        val role = FolderRole.entries.firstOrNull { it.name == parts[1] } ?: return null
        val uid = parts[2].toLongOrNull() ?: return null
        return role to uid
    }

    fun thread_token(role: FolderRole, key: String): String = "imap-t:${role.name}:$key"
}

object ImapTime {
    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    @Synchronized
    fun iso(epoch_ms: Long): String? =
        if (epoch_ms <= 0L) null else iso.format(java.util.Date(epoch_ms))

    fun parse_ms(iso: String?): Long? = iso?.let {
        runCatching { synchronized(this) { this.iso.parse(it)?.time } }.getOrNull()
    }
}

object ImapMapper {

    /** Groups messages by thread and returns one list item per conversation head. */
    fun to_mail_item(
        header: MessageHeader,
        role: FolderRole,
        account_email: String,
        thread_key: String,
        thread_count: Int,
        thread_unread: Int,
        body_snippet: String? = null,
    ): MailItem {
        val thread_token = if (thread_count > 1) ImapIds.thread_token(role, thread_key) else null
        val seen = header.seen
        val is_sent = role == FolderRole.sent
        val labels = runCatching { listOf(MailItemLabel(name = role.name)) }.getOrNull()
        val metadata = MailItemMetadata(
            is_read = seen,
            is_starred = header.flagged,
            is_trashed = role == FolderRole.trash,
            is_spam = role == FolderRole.spam,
            is_archived = role == FolderRole.archive,
            size_bytes = header.size_bytes,
            has_attachments = header.has_attachments,
            attachment_count = if (header.has_attachments) 1 else 0,
            message_ts = ImapTime.iso(header.date_epoch_ms),
            created_at = ImapTime.iso(header.date_epoch_ms),
        )
        return MailItem(
            id = ImapIds.item_id(role, header.uid),
            item_type = if (is_sent) "sent" else "received",
            folder_token = role.name.lowercase(),
            is_external = true,
            system_origin = true,
            thread_token = thread_token,
            thread_message_count = thread_count.takeIf { it > 1 },
            thread_unread_count = thread_unread.takeIf { it > 0 },
            created_at = ImapTime.iso(header.date_epoch_ms),
            message_ts = ImapTime.iso(header.date_epoch_ms),
            is_trashed = role == FolderRole.trash,
            is_spam = role == FolderRole.spam,
            is_archived = role == FolderRole.archive,
            is_read = seen,
            is_starred = header.flagged,
            has_attachments = header.has_attachments,
            attachment_count = if (header.has_attachments) 1 else 0,
            labels = labels,
            metadata = metadata,
        )
    }

    /**
     * Builds the envelope the UI expects. For IMAP accounts this is plaintext:
     * nothing is encrypted in transit between the app and its local store.
     */
    fun to_thread_message(
        header: MessageHeader,
        role: FolderRole,
    ): ThreadMessageItem = ThreadMessageItem(
        id = ImapIds.item_id(role, header.uid),
        item_type = if (role == FolderRole.sent) "sent" else "received",
        is_external = true,
        system_origin = true,
        message_ts = ImapTime.iso(header.date_epoch_ms),
        created_at = ImapTime.iso(header.date_epoch_ms),
        metadata = MailItemMetadata(
            is_read = header.seen,
            is_starred = header.flagged,
            size_bytes = header.size_bytes,
            has_attachments = header.has_attachments,
            attachment_count = if (header.has_attachments) 1 else 0,
            message_ts = ImapTime.iso(header.date_epoch_ms),
        ),
        is_read = header.seen,
        is_starred = header.flagged,
        is_trashed = role == FolderRole.trash,
        has_attachments = header.has_attachments,
        attachment_count = if (header.has_attachments) 1 else 0,
    )

    fun to_thread(
        role: FolderRole,
        thread_key: String,
        messages: List<MessageHeader>,
        unread: Int,
    ): MailThread {
        val newest = messages.maxByOrNull { it.date_epoch_ms }
        return MailThread(
            thread_token = ImapIds.thread_token(role, thread_key),
            message_count = messages.size,
            unread_count = unread,
            latest_ts = ImapTime.iso(newest?.date_epoch_ms ?: 0L),
            created_at = ImapTime.iso(messages.minOfOrNull { it.date_epoch_ms } ?: 0L),
        )
    }

    /** Normalizes a subject into a thread key, stripping Reply/Fwd prefixes. */
    fun thread_key_for(header: MessageHeader): String {
        val subject = header.subject.orEmpty()
            .replace(Regex("(?i)^((re|fw|fwd|aw|enc)(\\[\\d+\\])?:\\s*)+"), "")
            .trim()
        if (subject.isNotEmpty()) return subject.lowercase(Locale.ROOT)
        return header.message_id ?: "uid-${header.uid}"
    }
}

//
// Aster fork: opening a single IMAP message.
//
// The original `MailRepository.decrypt_single_thread_message` decrypts an
// envelope produced by the Aster server. IMAP messages are plaintext, so this
// reads the body straight from the server and builds the same
// ThreadMessageDecrypted the UI renders.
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
import org.astermail.android.api.mail.MailItemMetadata
import org.astermail.android.api.mail.ThreadMessageItem
import org.astermail.android.imap.ImapClient
import org.astermail.android.imap.ImapIds
import org.astermail.android.imap.ImapTime
import org.astermail.android.imap.MimeBodyReader
import org.astermail.android.mail.ThreadMessageDecrypted
import java.util.Locale

/**
 * Returns null when there is no IMAP account (the caller then uses the
 * original, Aster-encrypted path).
 */
suspend fun imap_open_message(
    context: Context,
    item: ThreadMessageItem,
): ThreadMessageDecrypted? = withContext(Dispatchers.IO) {
    val session = ImapSession(context)
    val account = session.account() ?: return@withContext null
    val password = session.load_password() ?: return@withContext null
    val (role, uid) = ImapIds.parse(item.id) ?: return@withContext null

    val client = ImapClient(account, password)
    try {
        client.open()
        val message = client.fetch_message(role, uid) ?: return@withContext null
        val body = MimeBodyReader.read(message)

        val subject = runCatching { message.subject }.getOrNull().orEmpty()
        val from = runCatching {
            (message.from?.firstOrNull() as? javax.mail.internet.InternetAddress)
        }.getOrNull()
        val sender_email = from?.address.orEmpty()
        val sender_name = from?.personal?.ifBlank { null }
            ?: sender_email.substringBefore('@').replaceFirstChar { it.uppercase(Locale.ROOT) }
        val to = runCatching {
            message.getRecipients(javax.mail.Message.RecipientType.TO)
                ?.mapNotNull { (it as? javax.mail.internet.InternetAddress)?.address }
                ?: emptyList()
        }.getOrDefault(emptyList())
        val cc = runCatching {
            message.getRecipients(javax.mail.Message.RecipientType.CC)
                ?.mapNotNull { (it as? javax.mail.internet.InternetAddress)?.address }
                ?: emptyList()
        }.getOrDefault(emptyList())
        val sent_at = runCatching { message.sentDate?.time }.getOrNull()
        val raw_headers = runCatching {
            message.allHeaders
                ?.toList()
                ?.mapNotNull { h ->
                    val values = h.value
                    val value = if (values is String) values else runCatching { (values as? Array<*>)?.joinToString(",") }.getOrNull()
                    value?.let { (h.name ?: "") to it }
                }
                ?: emptyList()
        }.getOrDefault(emptyList())

        val raw_item = item.copy(
            metadata = (item.metadata ?: MailItemMetadata()).copy(
                has_attachments = body.attachments.isNotEmpty(),
                attachment_count = body.attachments.size,
            ),
            has_attachments = body.attachments.isNotEmpty(),
            attachment_count = body.attachments.size,
            is_read = item.is_read ?: item.metadata?.is_read,
        )

        ThreadMessageDecrypted(
            id = item.id,
            sender_name = sender_name,
            sender_email = sender_email,
            to_label = to.joinToString(", "),
            timestamp = ImapTime.iso(sent_at ?: 0L) ?: item.message_ts.orEmpty(),
            body_text = body.text.orEmpty(),
            body_html = body.html,
            is_encrypted = false,
            is_read = item.is_read == true,
            raw_item = raw_item,
            to_addresses = to,
            cc_addresses = cc,
            has_attachments = body.attachments.isNotEmpty(),
            raw_headers = raw_headers,
            subject = subject,
            is_trashed = item.is_trashed == true,
        )
    } catch (error: org.astermail.android.imap.ImapFailure) {
        null
    } finally {
        client.close()
    }
}

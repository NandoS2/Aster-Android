//
// Aster fork: sending from an IMAP account over SMTP.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.fork

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.astermail.android.api.send.ExternalAttachmentPayload
import org.astermail.android.api.send.SimpleSendResponse
import org.astermail.android.imap.ImapFailure
import org.astermail.android.imap.OutgoingAttachment
import org.astermail.android.imap.OutgoingMail
import org.astermail.android.imap.SmtpSender

/**
 * Sends through SMTP when the current account is an IMAP account.
 * Returns null when there is no IMAP account, so the caller falls back to the
 * original Aster API send.
 */
suspend fun imap_send_email(
    context: Context,
    to: List<String>,
    cc: List<String>,
    bcc: List<String>,
    subject: String,
    body_html: String,
    attachments: List<ExternalAttachmentPayload>,
    extra_headers: Map<String, String> = emptyMap(),
): Result<SimpleSendResponse>? = withContext(Dispatchers.IO) {
    val session = ImapSession(context)
    val account = session.account() ?: return@withContext null
    val password = session.load_password() ?: return@withContext null

    val outgoing = OutgoingMail(
        to = to,
        cc = cc,
        bcc = bcc,
        subject = subject,
        html = body_html,
        attachments = attachments.mapNotNull { payload ->
            val bytes = runCatching { Base64.decode(payload.data, Base64.DEFAULT) }.getOrNull()
                ?: return@mapNotNull null
            OutgoingAttachment(
                bytes = bytes,
                filename = payload.filename,
                content_type = payload.content_type.ifBlank { "application/octet-stream" },
                content_id = payload.content_id,
            )
        },
        headers = extra_headers,
    )

    runCatching { SmtpSender(account, password).send(outgoing) }
        .map { SimpleSendResponse(success = true, message = "sent") }
        .recoverCatching { error ->
            val message = when (error) {
                is ImapFailure.Auth -> "Usuário ou senha do SMTP recusados"
                is ImapFailure.Connection -> "Falha ao enviar pelo SMTP: ${error.message}"
                else -> error.message ?: "Falha ao enviar"
            }
            throw java.io.IOException(message, error)
        }
}

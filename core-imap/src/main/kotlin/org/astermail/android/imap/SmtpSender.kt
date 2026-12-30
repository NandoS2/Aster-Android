//
// Aster fork: SMTP submission via Jakarta Mail.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.imap

import javax.mail.Authenticator
import javax.mail.Message
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.util.ByteArrayDataSource
import java.util.Date
import java.util.Properties

data class OutgoingAttachment(
    val bytes: ByteArray,
    val filename: String,
    val content_type: String,
    val content_id: String? = null,
)

data class OutgoingMail(
    val to: List<String>,
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val subject: String,
    val html: String,
    /** Plain-text fallback; derived from [html] when null. */
    val text: String? = null,
    val attachments: List<OutgoingAttachment> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
)

class SmtpSender(
    private val account: ImapAccount,
    private val password: String,
    private val debug: Boolean = false,
) {

    private fun session(): Session {
        val props = Properties().apply {
            setProperty("mail.smtp.host", account.smtp_host)
            setProperty("mail.smtp.port", account.smtp_port.toString())
            setProperty("mail.smtp.auth", "true")
            setProperty("mail.smtp.connectiontimeout", "20000")
            setProperty("mail.smtp.timeout", "60000")
            when (account.smtp_tls) {
                TlsMode.implicit -> {
                    setProperty("mail.smtp.ssl.enable", "true")
                    setProperty("mail.smtp.ssl.checkserveridentity", "true")
                }
                TlsMode.starttls -> {
                    setProperty("mail.smtp.starttls.enable", "true")
                    setProperty("mail.smtp.starttls.required", "true")
                    setProperty("mail.smtp.ssl.checkserveridentity", "true")
                }
                TlsMode.none -> {
                    // Explicitly allowed only when the user chose it.
                }
            }
        }
        return Session.getInstance(
            props,
            object : Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication =
                    PasswordAuthentication(account.username, password)
            },
        ).apply { this.debug = this@SmtpSender.debug }
    }

    /**
     * Sends [mail] and also copies it into the server's Sent folder: SMTP
     * itself does not store a copy.
     */
    fun send(mail: OutgoingMail) {
        val message = build(mail)
        try {
            Transport.send(message)
        } catch (e: javax.mail.AuthenticationFailedException) {
            throw ImapFailure.Auth("SMTP authentication failed")
        } catch (e: javax.mail.MessagingException) {
            throw ImapFailure.Connection("SMTP send failed: ${e.message}", e)
        }
        runCatching { append_to_sent(message) }
    }

    private fun build(mail: OutgoingMail): MimeMessage {
        val message = MimeMessage(session())
        message.setFrom(InternetAddress(account.email, account.display_name.ifBlank { null }))
        message.setRecipients(Message.RecipientType.TO, mail.to.to_internet_addresses())
        if (mail.cc.isNotEmpty()) {
            message.setRecipients(Message.RecipientType.CC, mail.cc.to_internet_addresses())
        }
        if (mail.bcc.isNotEmpty()) {
            message.setRecipients(Message.RecipientType.BCC, mail.bcc.to_internet_addresses())
        }
        message.subject = mail.subject
        message.sentDate = Date()
        mail.headers.forEach { (name, value) -> message.setHeader(name, value) }

        val text = mail.text ?: mail.html.to_plain_text()
        if (mail.attachments.isEmpty()) {
            set_content(message, text, mail.html)
        } else {
            val mixed = MimeMultipart("mixed")
            val body_part = MimeBodyPart()
            set_content(body_part, text, mail.html)
            mixed.addBodyPart(body_part)
            mail.attachments.forEach { attachment ->
                val part = MimeBodyPart()
                part.dataHandler = javax.activation.DataHandler(
                    ByteArrayDataSource(attachment.bytes, attachment.content_type),
                )
                part.fileName = attachment.filename
                attachment.content_id?.let { part.setHeader("Content-ID", "<$it>") }
                if (attachment.content_id != null) part.disposition = MimeBodyPart.INLINE
                mixed.addBodyPart(part)
            }
            message.setContent(mixed)
        }
        message.saveChanges()
        return message
    }

    /** APPEND to the configured Sent folder, best effort. */
    private fun append_to_sent(message: MimeMessage) {
        val proto = if (account.imap_tls == TlsMode.none) "imap" else "imaps"
        val props = Properties().apply {
            setProperty("mail.store.protocol", proto)
            setProperty("mail.$proto.host", account.imap_host)
            setProperty("mail.$proto.port", account.imap_port.toString())
            when (account.imap_tls) {
                TlsMode.implicit -> setProperty("mail.imaps.ssl.enable", "true")
                TlsMode.starttls -> setProperty("mail.imaps.starttls.enable", "true")
                TlsMode.none -> Unit
            }
        }
        val store = Session.getInstance(props).getStore(proto)
        try {
            store.connect(account.imap_host, account.imap_port, account.username, password)
            val folder = store.getFolder(account.folder_for(FolderRole.sent))
            if (!folder.exists()) folder.create(javax.mail.Folder.HOLDS_MESSAGES)
            message.setFlag(javax.mail.Flags.Flag.SEEN, true)
            folder.appendMessages(arrayOf(message))
        } finally {
            runCatching { store.close() }
        }
    }

    private fun List<String>.to_internet_addresses(): Array<InternetAddress> =
        mapNotNull { raw ->
            runCatching { InternetAddress(raw.trim(), false) }.getOrNull()
        }.toTypedArray()
}

/** Very small HTML -> text reduction for the multipart/alternative fallback. */
fun String.to_plain_text(): String = this
    .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
    .replace(Regex("(?i)<br\\s*/?>"), "\n")
    .replace(Regex("(?i)</(p|div|li|tr|h[1-6])>"), "\n")
    .replace(Regex("<[^>]+>"), " ")
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace(Regex("[ \\t]{2,}"), " ")
    .replace(Regex("\\n{3,}"), "\n\n")
    .trim()

private fun set_content(part: javax.mail.internet.MimePart, text: String, html: String) {
    if (html.isBlank()) {
        part.setText(text, "utf-8")
        return
    }
    val alternative = MimeMultipart("alternative")
    alternative.addBodyPart(MimeBodyPart().apply { setText(text, "utf-8") })
    alternative.addBodyPart(MimeBodyPart().apply { setContent(html, "text/html; charset=utf-8") })
    part.setContent(alternative)
}

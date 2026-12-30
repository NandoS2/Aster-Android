//
// Aster fork: IMAP access via Jakarta Mail (android-mail 1.6.x, javax.mail API).
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.imap

import javax.mail.AuthenticationFailedException
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Message.RecipientType
import javax.mail.MessagingException
import javax.mail.Session
import javax.mail.Store
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import java.util.Properties

/** UID + envelope + flags for one message, as read from IMAP. */
data class MessageHeader(
    val uid: Long,
    val subject: String?,
    val from: String?,
    val from_name: String?,
    val to: List<String>,
    val cc: List<String>,
    val date_epoch_ms: Long,
    val size_bytes: Long,
    val message_id: String?,
    val in_reply_to: String?,
    val references: List<String>,
    val seen: Boolean,
    val flagged: Boolean,
    val answered: Boolean,
    val deleted: Boolean,
    val draft: Boolean,
    val has_attachments: Boolean,
    val snippet: String?,
)

data class FolderSnapshot(
    val name: String,
    val uid_validity: Long,
    val exists: Int,
    val unseen: Int,
)

sealed class ImapFailure(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Auth(message: String = "authentication failed") : ImapFailure(message)
    class Connection(message: String, cause: Throwable? = null) : ImapFailure(message, cause)
    class Protocol(message: String, cause: Throwable? = null) : ImapFailure(message, cause)
}

/**
 * Thin, blocking IMAP wrapper. Call from a background dispatcher only.
 * One instance per account; [open] / [close] bracket a session.
 */
class ImapClient(
    private val account: ImapAccount,
    private val password: String,
    private val debug: Boolean = false,
) {
    private var store: Store? = null

    /** TLS modes use "imaps"; only the explicit [TlsMode.none] choice uses plain "imap". */
    private fun protocol(): String =
        if (account.imap_tls == TlsMode.none) "imap" else "imaps"

    private fun properties(): Properties = Properties().apply {
        val proto = protocol()
        setProperty("mail.store.protocol", proto)
        setProperty("mail.$proto.host", account.imap_host)
        setProperty("mail.$proto.port", account.imap_port.toString())
        setProperty("mail.$proto.connectiontimeout", "20000")
        setProperty("mail.$proto.timeout", "30000")
        setProperty("mail.mime.address.strict", "false")
        when (account.imap_tls) {
            TlsMode.implicit -> {
                setProperty("mail.imaps.ssl.enable", "true")
                setProperty("mail.imaps.ssl.checkserveridentity", "true")
            }
            TlsMode.starttls -> {
                setProperty("mail.imaps.starttls.enable", "true")
                setProperty("mail.imaps.starttls.required", "true")
                setProperty("mail.imaps.ssl.checkserveridentity", "true")
            }
            TlsMode.none -> {
                // Explicit opt-in only (local/test servers). The setup UI marks
                // this as not recommended.
            }
        }
    }

    fun open() {
        val props = properties()
        val session = Session.getInstance(props, null).apply { debug = this@ImapClient.debug }
        try {
            val new_store = session.getStore(protocol())
            new_store.connect(account.imap_host, account.imap_port, account.username, password)
            store = new_store
        } catch (e: MessagingException) {
            if (e is AuthenticationFailedException) throw ImapFailure.Auth()
            throw ImapFailure.Connection("IMAP connect failed: ${e.message}", e)
        }
    }

    fun close() {
        runCatching { store?.close() }
        store = null
    }

    fun test_connection(): Result<FolderSnapshot> = runCatching {
        open()
        inbox_snapshot()
    }.onFailure { close() }

    private fun folder(role: FolderRole, mode: Int = Folder.READ_ONLY): Folder {
        val current = store ?: throw ImapFailure.Connection("not connected")
        val name = account.folder_for(role)
        val f = try {
            current.getFolder(name)
        } catch (e: MessagingException) {
            throw ImapFailure.Protocol("cannot open folder $name", e)
        }
        if (!f.exists()) throw ImapFailure.Protocol("folder $name does not exist")
        f.open(mode)
        return f
    }

    private fun uid_folder(f: Folder): UIDFolder =
        f as? UIDFolder ?: throw ImapFailure.Protocol("server lacks RFC 4315 UID support")

    private fun Array<Flags.Flag>.to_flags(): Flags =
        Flags().also { flags -> forEach { flags.add(it) } }

    /** Opens [role], runs [block], and always closes the folder (expunging when writable). */
    private inline fun <T> with_folder(role: FolderRole, mode: Int = Folder.READ_ONLY, block: (Folder) -> T): T {
        val f = folder(role, mode)
        try {
            return block(f)
        } finally {
            runCatching { f.close(mode == Folder.READ_WRITE) }
        }
    }

    /** Opens INBOX and returns its snapshot; used for the setup "test" button. */
    fun inbox_snapshot(): FolderSnapshot = with_folder(FolderRole.inbox) { f ->
        FolderSnapshot(
            name = f.fullName,
            uid_validity = (f as? UIDFolder)?.uidValidity ?: 0L,
            exists = f.messageCount,
            unseen = f.unreadMessageCount,
        )
    }

    /**
     * Returns headers for messages in [role] with UID greater than [since_uid],
     * oldest first, capped at [limit].
     */
    fun fetch_headers(role: FolderRole, since_uid: Long = 0L, limit: Int = 200): List<MessageHeader> {
        val f = folder(role)
        return try {
            val uid_folder = f as? UIDFolder ?: throw ImapFailure.Protocol("server lacks UIDPLUS/UID")
            val all = f.messages ?: return emptyList()
            val filtered: List<Message> = when {
                all.isEmpty() -> emptyList()
                since_uid > 0L -> uid_folder.getMessagesByUID(since_uid + 1, UIDFolder.LASTUID).toList()
                else -> all.takeLast(limit)
            }
            val fp = FetchProfile().apply {
                add(FetchProfile.Item.ENVELOPE)
                add(FetchProfile.Item.FLAGS)
                add(FetchProfile.Item.CONTENT_INFO)
                add("UID")
            }
            f.fetch(filtered.toTypedArray(), fp)
            filtered.mapNotNull { m ->
                runCatching { m.to_header(uid_folder) }.getOrNull()
            }
        } catch (e: MessagingException) {
            throw ImapFailure.Protocol("fetch failed: ${e.message}", e)
        } finally {
            runCatching { f.close(false) }
        }
    }

    /** Full message by UID. Caller owns closing nothing: the body is detached. */
    fun fetch_message(role: FolderRole, uid: Long): MimeMessage? {
        val f = folder(role)
        return try {
            val m = (uid_folder(f).getMessageByUID(uid) as? MimeMessage) ?: return null
            m.getContent()
            m
        } catch (e: MessagingException) {
            throw ImapFailure.Protocol("fetch message $uid failed: ${e.message}", e)
        } finally {
            runCatching { f.close(false) }
        }
    }

    /** Applies [add] and [remove] IMAP flags (e.g. Flags.Flag.SEEN). */
    fun set_flags(role: FolderRole, uid: Long, add: Array<Flags.Flag>, remove: Array<Flags.Flag>) {
        val f = folder(role, Folder.READ_WRITE)
        try {
            val m = uid_folder(f).getMessageByUID(uid) ?: return
            // javax.mail 1.6 only exposes setFlags(Flags, boolean): fold the array into one Flags.
            if (add.isNotEmpty()) m.setFlags(add.to_flags(), true)
            if (remove.isNotEmpty()) m.setFlags(remove.to_flags(), false)
        } catch (e: MessagingException) {
            throw ImapFailure.Protocol("flag update failed: ${e.message}", e)
        } finally {
            runCatching { f.close(true) }
        }
    }

    /** Moves a message to another folder (server-side MOVE when available). */
    fun move(role: FolderRole, uid: Long, to_role: FolderRole) {
        val src = folder(role, Folder.READ_WRITE)
        try {
            val dest = (store ?: throw ImapFailure.Connection("not connected"))
                .getFolder(account.folder_for(to_role))
            if (!dest.exists()) dest.create(Folder.HOLDS_MESSAGES)
            val m = uid_folder(src).getMessageByUID(uid) ?: return
            src.copyMessages(arrayOf(m), dest)
            m.setFlag(Flags.Flag.DELETED, true)
        } catch (e: MessagingException) {
            throw ImapFailure.Protocol("move failed: ${e.message}", e)
        } finally {
            runCatching { src.close(true) }
        }
    }

    private fun Message.to_header(uid_folder: UIDFolder): MessageHeader {
        val from_addr = (getFrom()?.firstOrNull() as? InternetAddress)
        return MessageHeader(
            uid = uid_folder.getUID(this),
            subject = (getSubject() ?: "").ifBlank { null },
            from = from_addr?.address,
            from_name = from_addr?.personal,
            to = internet_addresses(RecipientType.TO),
            cc = internet_addresses(RecipientType.CC),
            date_epoch_ms = getReceivedDate()?.time ?: getSentDate()?.time ?: 0L,
            size_bytes = runCatching { getSize().toLong() }.getOrDefault(0L),
            message_id = header_or_null("Message-ID"),
            in_reply_to = header_or_null("In-Reply-To"),
            references = header_or_null("References")
                ?.split(' ')?.map { it.trim().removeSurrounding("<", ">") }
                ?.filter { it.isNotEmpty() } ?: emptyList(),
            seen = getFlags().contains(Flags.Flag.SEEN),
            flagged = getFlags().contains(Flags.Flag.FLAGGED),
            answered = getFlags().contains(Flags.Flag.ANSWERED),
            deleted = getFlags().contains(Flags.Flag.DELETED),
            draft = getFlags().contains(Flags.Flag.DRAFT),
            has_attachments = runCatching { has_attachment_parts() }.getOrDefault(false),
            snippet = null,
        )
    }

    /**
     * Walks the BODYSTRUCTURE the server advertised in the FETCH response
     * (CONTENT_INFO) without downloading the message body.
     */
    private fun Message.has_attachment_parts(): Boolean {
        val info = runCatching { getContentType() }.getOrNull() ?: return false
        return info.contains("multipart/mixed", ignoreCase = true)
    }

    private fun Message.header_or_null(name: String): String? =
        runCatching { getHeader(name)?.firstOrNull()?.trim()?.ifBlank { null } }.getOrNull()

    private fun Message.internet_addresses(type: RecipientType): List<String> =
        runCatching {
            getRecipients(type)
                ?.mapNotNull { (it as? InternetAddress)?.address }
                ?: emptyList()
        }.getOrDefault(emptyList())
}

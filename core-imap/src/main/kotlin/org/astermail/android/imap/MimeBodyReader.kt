//
// Aster fork: plaintext MIME body extraction for IMAP-backed accounts.
//
// Aster accounts carry PGP/ratchet-encrypted payloads that the original code
// decrypts. IMAP accounts get ordinary RFC 5322 mail, so the body is read
// directly and the envelope is plaintext.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.imap

import java.io.ByteArrayOutputStream
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.internet.MimeMessage

/** Rendered view of a plaintext message. */
data class MessageBody(
    val text: String?,
    val html: String?,
    val attachments: List<AttachmentPart>,
    val inline_images: List<AttachmentPart>,
)

data class AttachmentPart(
    val index: Int,
    val filename: String,
    val mime_type: String,
    val size_bytes: Long,
    val content_id: String?,
    val is_inline: Boolean,
)

/**
 * Walks the MIME tree once, collecting the best text part, the HTML part and
 * any attachments. Attachment bytes are left in IMAP and fetched on demand by
 * [MimeMessageSource] instead of being held in memory.
 */
object MimeBodyReader {

    fun read(message: MimeMessage): MessageBody {
        val state = WireState()
        walk(message, message, state)
        return MessageBody(
            text = state.text?.trim()?.ifBlank { null },
            html = state.html?.ifBlank { null },
            attachments = state.attachments,
            inline_images = state.inline_images,
        )
    }

    /** First 200 characters of the text body, for the list preview. */
    fun snippet(text: String?): String? =
        text?.replace(Regex("\\s+"), " ")?.trim()?.take(200)?.ifBlank { null }

    private class WireState {
        var text: String? = null
        var html: String? = null
        val attachments = mutableListOf<AttachmentPart>()
        val inline_images = mutableListOf<AttachmentPart>()
        var next_index = 0
    }

    private fun walk(part: Part, message: Part, state: WireState) {
        val disposition = runCatching { part.disposition }.getOrNull()
        val filename = runCatching { part.fileName }.getOrNull()
        val content_type = runCatching { part.contentType }.getOrNull().orEmpty()
        val content_id = runCatching { part.getHeader("Content-ID")?.firstOrNull() }.getOrNull()
        val is_attachment = disposition.equals(Part.ATTACHMENT, ignoreCase = true)
        val has_name = !filename.isNullOrBlank()

        if (is_attachment || (has_name && disposition?.equals(Part.INLINE, ignoreCase = true) != true)) {
            val meta = AttachmentPart(
                index = state.next_index++,
                filename = filename?.ifBlank { null } ?: "attachment-${state.next_index}",
                mime_type = content_type.substringBefore(';').trim(),
                size_bytes = runCatching { part.size.toLong() }.getOrDefault(-1L),
                content_id = content_id,
                is_inline = disposition.equals(Part.INLINE, ignoreCase = true) || content_id != null,
            )
            if (meta.is_inline && meta.mime_type.startsWith("image/", ignoreCase = true)) {
                state.inline_images += meta
            } else {
                state.attachments += meta
            }
            return
        }

        val content = runCatching { part.content }.getOrNull()
        when {
            content is Multipart -> {
                for (i in 0 until content.count) {
                    content.getBodyPart(i)?.let { walk(it, message, state) }
                }
            }
            content_type.startsWith("text/plain", ignoreCase = true) && state.text == null -> {
                state.text = runCatching { part.content as? String }.getOrNull()
            }
            content_type.startsWith("text/html", ignoreCase = true) && state.html == null -> {
                state.html = runCatching { part.content as? String }.getOrNull()
            }
            content is java.io.InputStream -> {
                // Rare leaf with no disposition: treat non-text stream as opaque attachment.
                if (!content_type.startsWith("text/", ignoreCase = true) &&
                    !content_type.startsWith("multipart/", ignoreCase = true)
                ) {
                    state.attachments += AttachmentPart(
                        index = state.next_index++,
                        filename = filename ?: "part-${state.next_index}",
                        mime_type = content_type.substringBefore(';').trim(),
                        size_bytes = -1L,
                        content_id = content_id,
                        is_inline = false,
                    )
                }
            }
        }
    }

    /** One attachment's bytes by index, preserving the order seen in [read]. */
    fun read_attachment(message: MimeMessage, index: Int): ByteArray? {
        val found = ArrayList<Part>()
        collect_parts(message, found)
        val part = found.getOrNull(index) ?: return null
        return runCatching {
            val out = ByteArrayOutputStream()
            part.inputStream.use { it.copyTo(out) }
            out.toByteArray()
        }.getOrNull()
    }

    private fun collect_parts(part: Part, out: MutableList<Part>) {
        val disposition = runCatching { part.disposition }.getOrNull()
        val filename = runCatching { part.fileName }.getOrNull()
        if (disposition.equals(Part.ATTACHMENT, ignoreCase = true) || !filename.isNullOrBlank()) {
            out += part
            return
        }
        val content = runCatching { part.content }.getOrNull()
        if (content is Multipart) {
            for (i in 0 until content.count) content.getBodyPart(i)?.let { collect_parts(it, out) }
        }
    }
}

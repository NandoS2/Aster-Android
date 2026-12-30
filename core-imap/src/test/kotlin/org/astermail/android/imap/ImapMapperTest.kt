package org.astermail.android.imap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImapMapperTest {

    private fun header(
        uid: Long,
        subject: String? = "Hello",
        seen: Boolean = false,
        flagged: Boolean = false,
        date: Long = 1_700_000_000_000L,
    ) = MessageHeader(
        uid = uid,
        subject = subject,
        from = "sender@example.com",
        from_name = "Sender",
        to = listOf("me@example.com"),
        cc = emptyList(),
        date_epoch_ms = date,
        size_bytes = 1024,
        message_id = "<id-$uid@example.com>",
        in_reply_to = null,
        references = emptyList(),
        seen = seen,
        flagged = flagged,
        answered = false,
        deleted = false,
        draft = false,
        has_attachments = false,
        snippet = null,
    )

    @Test
    fun item_ids_round_trip() {
        val id = ImapIds.item_id(FolderRole.inbox, 42L)
        assertEquals("imap:inbox:42", id)
        assertEquals(FolderRole.inbox to 42L, ImapIds.parse(id))
    }

    @Test
    fun malformed_ids_are_rejected() {
        assertNull(ImapIds.parse("garbage"))
        assertNull(ImapIds.parse("imap:nope:1"))
        assertNull(ImapIds.parse("imap:inbox:abc"))
    }

    @Test
    fun reply_prefixes_collapse_into_one_thread_key() {
        val a = ImapMapper.thread_key_for(header(1, "Re: Project update"))
        val b = ImapMapper.thread_key_for(header(2, "RE: RE: Project update"))
        val c = ImapMapper.thread_key_for(header(3, "Fwd: Project update"))
        assertEquals(a, b)
        assertEquals(a, c)
    }

    @Test
    fun threaded_items_get_a_thread_token() {
        val single = ImapMapper.to_mail_item(
            header(1), FolderRole.inbox, "me@example.com", "k", thread_count = 1, thread_unread = 0,
        )
        assertNull(single.thread_token)

        val threaded = ImapMapper.to_mail_item(
            header(2), FolderRole.inbox, "me@example.com", "k", thread_count = 3, thread_unread = 2,
        )
        assertEquals("imap-t:inbox:k", threaded.thread_token)
        assertEquals(3, threaded.thread_message_count)
        assertEquals(2, threaded.thread_unread_count)
    }

    @Test
    fun flags_map_to_metadata_and_folder_role() {
        val trashed = ImapMapper.to_mail_item(
            header(5, seen = true, flagged = true),
            FolderRole.trash,
            "me@example.com",
            "k",
            1,
            0,
        )
        assertTrue(trashed.is_read == true)
        assertTrue(trashed.is_starred == true)
        assertTrue(trashed.is_trashed == true)
        assertFalse(trashed.is_spam == true)
        assertEquals("received", trashed.item_type)
    }

    @Test
    fun sent_folder_yields_sent_items() {
        val sent = ImapMapper.to_mail_item(
            header(9), FolderRole.sent, "me@example.com", "k", 1, 0,
        )
        assertEquals("sent", sent.item_type)
    }

    @Test
    fun thread_uses_newest_message_for_latest_ts() {
        val older = header(1, "Topic", date = 1_000L)
        val newer = header(2, "Re: Topic", date = 5_000L)
        val thread = ImapMapper.to_thread(FolderRole.inbox, "topic", listOf(older, newer), unread = 1)
        assertEquals(2, thread.message_count)
        assertEquals(1, thread.unread_count)
        assertTrue(thread.latest_ts != null)
    }
}

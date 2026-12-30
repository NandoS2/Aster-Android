package org.astermail.android.imap

import org.junit.Assert.assertEquals
import org.junit.Test

class ImapAccountTest {

    @Test
    fun inbox_is_always_the_default_folder() {
        val account = ImapAccount(
            email = "me@example.com",
            imap_host = "mail.example.com",
            smtp_host = "mail.example.com",
        )
        assertEquals("INBOX", account.folder_for(FolderRole.inbox))
    }

    @Test
    fun unknown_roles_fall_back_to_uppercase_name() {
        val account = ImapAccount(
            email = "me@example.com",
            imap_host = "mail.example.com",
            smtp_host = "mail.example.com",
            folders = mapOf(
                FolderRole.inbox to "INBOX",
                FolderRole.sent to "Sent Items",
            ),
        )
        assertEquals("Sent Items", account.folder_for(FolderRole.sent))
        assertEquals("TRASH", account.folder_for(FolderRole.trash))
    }

    @Test
    fun default_ports_match_tls_mode() {
        assertEquals(993, guess_imap_port("x", TlsMode.implicit))
        assertEquals(143, guess_imap_port("x", TlsMode.starttls))
        assertEquals(465, guess_smtp_port(TlsMode.implicit))
        assertEquals(587, guess_smtp_port(TlsMode.starttls))
        assertEquals(25, guess_smtp_port(TlsMode.none))
    }
}

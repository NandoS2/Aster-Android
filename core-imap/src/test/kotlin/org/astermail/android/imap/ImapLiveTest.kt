//
// Aster fork: live IMAP/SMTP test.
//
// Skipped unless the environment describes a real server:
//
//   ASTER_IT_IMAP_HOST, ASTER_IT_IMAP_PORT (default 993),
//   ASTER_IT_IMAP_TLS (implicit|starttls|none, default implicit),
//   ASTER_IT_SMTP_HOST, ASTER_IT_SMTP_PORT (default 587),
//   ASTER_IT_SMTP_TLS (default starttls),
//   ASTER_IT_USER, ASTER_IT_PASSWORD,
//   ASTER_IT_TO (recipient; defaults to the same user)
//
// Run from a machine that can reach the server:
//   ./gradlew :core-imap:testDebugUnitTest --tests '*ImapLiveTest' \
//       -Dorg.gradle.jvmargs=... (env vars are enough; no flags needed)
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.imap

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import javax.mail.Flags

class ImapLiveTest {

    private fun env(name: String, default: String? = null): String? =
        System.getenv(name)?.takeIf { it.isNotBlank() } ?: default

    private fun account(): ImapAccount? {
        val host = env("ASTER_IT_IMAP_HOST") ?: return null
        val user = env("ASTER_IT_USER") ?: return null
        val pass = env("ASTER_IT_PASSWORD") ?: return null
        return ImapAccount(
            email = user,
            display_name = "Aster IT",
            imap_host = host,
            imap_port = env("ASTER_IT_IMAP_PORT", "993")!!.toInt(),
            imap_tls = TlsMode.valueOf(env("ASTER_IT_IMAP_TLS", "implicit")!!),
            smtp_host = env("ASTER_IT_SMTP_HOST", host)!!,
            smtp_port = env("ASTER_IT_SMTP_PORT", "587")!!.toInt(),
            smtp_tls = TlsMode.valueOf(env("ASTER_IT_SMTP_TLS", "starttls")!!),
            username = user,
        )
    }

    private fun skip_unless_configured(): ImapAccount? {
        val account = account()
        assumeTrue("ASTER_IT_IMAP_HOST/USER/PASSWORD not set", account != null)
        return account
    }

    @Test
    fun login_and_read_inbox_snapshot() {
        val account = skip_unless_configured()!!
        val client = ImapClient(account, System.getenv("ASTER_IT_PASSWORD"))
        try {
            val snapshot = client.test_connection().getOrThrow()
            assertTrue("INBOX should exist", snapshot.name.isNotBlank())
            assertTrue("unread count must be sane", snapshot.unseen >= 0)
            println("INBOX: ${snapshot.exists} messages, ${snapshot.unseen} unread, uidvalidity=${snapshot.uid_validity}")
        } finally {
            client.close()
        }
    }

    @Test
    fun fetch_headers_and_first_message() {
        val account = skip_unless_configured()!!
        val client = ImapClient(account, System.getenv("ASTER_IT_PASSWORD"))
        try {
            client.open()
            val headers = client.fetch_headers(FolderRole.inbox, limit = 10)
            println("fetched ${headers.size} headers")
            headers.firstOrNull()?.let { header ->
                assertTrue(header.uid > 0)
                val message = client.fetch_message(FolderRole.inbox, header.uid)
                assertNotNull("message body should be fetchable for uid ${header.uid}", message)
            }
        } finally {
            client.close()
        }
    }

    @Test
    fun flags_round_trip() {
        val account = skip_unless_configured()!!
        val client = ImapClient(account, System.getenv("ASTER_IT_PASSWORD"))
        try {
            client.open()
            val header = client.fetch_headers(FolderRole.inbox, limit = 1).firstOrNull()
            assumeTrue("INBOX is empty; flags test skipped", header != null)
            val uid = header!!.uid
            // Snapshot the original flag and restore it, so the test never
            // changes what the user sees in a real mailbox.
            val was_flagged = header.flagged
            try {
                client.set_flags(FolderRole.inbox, uid, arrayOf(Flags.Flag.FLAGGED), emptyArray())
                val flagged = client.fetch_headers(FolderRole.inbox, limit = 20).firstOrNull { it.uid == uid }
                assertTrue("FLAGGED should be set", flagged?.flagged == true)
                client.set_flags(FolderRole.inbox, uid, emptyArray(), arrayOf(Flags.Flag.FLAGGED))
                val cleared = client.fetch_headers(FolderRole.inbox, limit = 20).firstOrNull { it.uid == uid }
                assertTrue("FLAGGED should be cleared", cleared?.flagged == false)
            } finally {
                if (was_flagged) {
                    client.set_flags(FolderRole.inbox, uid, arrayOf(Flags.Flag.FLAGGED), emptyArray())
                }
            }
        } finally {
            client.close()
        }
    }

    @Test
    fun send_to_self_and_see_it_in_inbox() {
        val account = skip_unless_configured()!!
        val to = env("ASTER_IT_TO", account.email)!!
        val marker = "aster-imap-it-${System.currentTimeMillis()}"
        val before = runCatching {
            val probe = ImapClient(account, System.getenv("ASTER_IT_PASSWORD"))
            try {
                probe.open()
                probe.fetch_headers(FolderRole.inbox, limit = 5).maxOfOrNull { h -> h.uid } ?: 0L
            } finally {
                probe.close()
            }
        }.getOrDefault(0L)

        SmtpSender(account, System.getenv("ASTER_IT_PASSWORD")).send(
            OutgoingMail(
                to = listOf(to),
                subject = marker,
                html = "<p>integration test $marker</p>",
            ),
        )

        // SMTP delivery is asynchronous: poll INBOX for up to 60s.
        val client = ImapClient(account, System.getenv("ASTER_IT_PASSWORD"))
        try {
            client.open()
            val deadline = System.currentTimeMillis() + 60_000
            var found: MessageHeader? = null
            while (System.currentTimeMillis() < deadline && found == null) {
                found = client.fetch_headers(FolderRole.inbox, limit = 20)
                    .firstOrNull { it.uid > before && it.subject == marker }
                if (found == null) Thread.sleep(3_000)
            }
            assertNotNull("message '$marker' did not arrive in INBOX within 60s", found)
            val body = client.fetch_message(FolderRole.inbox, found!!.uid)
            assertNotNull("body should fetch", body)
            println("round trip ok: uid=${found.uid} subject=${found.subject}")
        } finally {
            client.close()
        }
    }
}

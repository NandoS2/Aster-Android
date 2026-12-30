//
// Aster fork: IMAP/SMTP account model.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.imap

/** Standard roles a folder can play. Unknown folders get [custom]. */
enum class FolderRole {
    inbox,
    sent,
    drafts,
    trash,
    spam,
    archive,
    custom,
}

data class ImapFolder(
    val name: String,
    val role: FolderRole = FolderRole.custom,
)

/**
 * Everything needed to talk to one mail server. The password never leaves the
 * device: it is stored in [ImapCredentialsStore] and only handed to
 * [ImapClient] per operation.
 */
data class ImapAccount(
    val email: String,
    val display_name: String = "",
    val imap_host: String,
    val imap_port: Int = 993,
    val imap_tls: TlsMode = TlsMode.implicit,
    val smtp_host: String,
    val smtp_port: Int = 587,
    val smtp_tls: TlsMode = TlsMode.starttls,
    val username: String = email,
    val folders: Map<FolderRole, String> = empty_map(),
) {
    companion object {
        private fun empty_map(): Map<FolderRole, String> = mapOf(
            FolderRole.inbox to "INBOX",
        )
    }

    fun folder_for(role: FolderRole): String = folders[role] ?: role.name.uppercase()
}

enum class TlsMode {
    implicit,
    starttls,
    none,
}

/**
 * Turns common host patterns into a first guess so the setup screen can
 * pre-fill ports. Always overridable by the user.
 */
fun guess_imap_port(host: String, tls: TlsMode = TlsMode.implicit): Int = when {
    tls == TlsMode.implicit -> 993
    tls == TlsMode.starttls -> 143
    else -> 143
}

fun guess_smtp_port(tls: TlsMode): Int = when (tls) {
    TlsMode.implicit -> 465
    TlsMode.starttls -> 587
    TlsMode.none -> 25
}

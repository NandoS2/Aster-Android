//
// Aster fork: inbox bridge between MailRepository and IMAP.
//
// MailRepository.fetch_inbox asks this bridge first. It returns null for
// Aster accounts, so the original code path keeps running untouched.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.fork

import android.content.Context
import org.astermail.android.imap.FolderRole
import org.astermail.android.mail.InboxPage

/**
 * Maps the folder identifiers the UI passes (`inbox`, `sent`, `trash`, ... or a
 * label name) onto an IMAP role. Unknown names are treated as the inbox so that
 * every list the UI can open still renders something instead of failing.
 */
fun imap_role_for(item_type: String?, label_token: String?): FolderRole {
    val key = (label_token ?: item_type ?: "inbox").trim().lowercase()
    return when (key) {
        "inbox", "received" -> FolderRole.inbox
        "sent" -> FolderRole.sent
        "drafts", "draft" -> FolderRole.drafts
        "trash", "deleted" -> FolderRole.trash
        "spam", "junk" -> FolderRole.spam
        "archive", "archived", "all", "all_mail" -> FolderRole.archive
        else -> FolderRole.inbox
    }
}

suspend fun imap_inbox_page(
    context: Context,
    limit: Int,
    item_type: String?,
    label_token: String?,
    cursor: String?,
): InboxPage? {
    val session = ImapSession(context)
    val account = session.account() ?: return null
    val password = session.load_password() ?: return null
    val role = imap_role_for(item_type, label_token)
    return ImapMailSource(context)
        .fetch_inbox(account, password, role, limit, cursor)
        .getOrThrow()
}

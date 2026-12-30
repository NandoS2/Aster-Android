//
// Aster fork: IMAP account setup.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.fork

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.imap.ImapAccount
import org.astermail.android.imap.ImapClient
import org.astermail.android.imap.ImapFailure
import org.astermail.android.imap.TlsMode
import javax.inject.Inject

data class ImapSetupUiState(
    val email: String = "",
    val imap_host: String = "",
    val imap_port: String = "993",
    val imap_tls: TlsMode = TlsMode.implicit,
    val smtp_host: String = "",
    val smtp_port: String = "587",
    val smtp_tls: TlsMode = TlsMode.starttls,
    val username: String = "",
    val password: String = "",
    val advanced_open: Boolean = false,
    val testing: Boolean = false,
    val test_result: String? = null,
    val test_ok: Boolean = false,
    val error: String? = null,
    val signed_in: Boolean = false,
) {
    val can_submit: Boolean
        get() = email.isNotBlank() && imap_host.isNotBlank() && smtp_host.isNotBlank() &&
            username.isNotBlank() && password.isNotEmpty() && !testing
}

@HiltViewModel
class ImapSetupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val session = ImapSession(context)

    private val _state = MutableStateFlow(
        ImapSetupUiState().let { initial ->
            val existing = session.account()
            if (existing == null) initial else initial.copy(
                email = existing.email,
                imap_host = existing.imap_host,
                imap_port = existing.imap_port.toString(),
                imap_tls = existing.imap_tls,
                smtp_host = existing.smtp_host,
                smtp_port = existing.smtp_port.toString(),
                smtp_tls = existing.smtp_tls,
                username = existing.username,
            )
        },
    )
    val state: StateFlow<ImapSetupUiState> = _state.asStateFlow()

    fun on_email(value: String) {
        val host_guess = value.substringAfter('@', "").trim()
        _state.value = _state.value.copy(
            email = value,
            username = _state.value.username.ifBlank { value },
            imap_host = _state.value.imap_host.ifBlank { "imap.$host_guess".takeIf { host_guess.contains('.') }.orEmpty() },
            smtp_host = _state.value.smtp_host.ifBlank { "smtp.$host_guess".takeIf { host_guess.contains('.') }.orEmpty() },
        )
    }

    fun on_imap_host(value: String) = _state.update { it.copy(imap_host = value) }
    fun on_imap_port(value: String) = _state.update { it.copy(imap_port = value.filter(Char::isDigit)) }
    fun on_imap_tls(value: TlsMode) = _state.update { it.copy(imap_tls = value) }
    fun on_smtp_host(value: String) = _state.update { it.copy(smtp_host = value) }
    fun on_smtp_port(value: String) = _state.update { it.copy(smtp_port = value.filter(Char::isDigit)) }
    fun on_smtp_tls(value: TlsMode) = _state.update { it.copy(smtp_tls = value) }
    fun on_username(value: String) = _state.update { it.copy(username = value) }
    fun on_password(value: String) = _state.update { it.copy(password = value) }
    fun toggle_advanced() = _state.update { it.copy(advanced_open = !it.advanced_open) }

    private fun snapshot(): ImapAccount? {
        val s = _state.value
        return runCatching {
            ImapAccount(
                email = s.email.trim(),
                imap_host = s.imap_host.trim(),
                imap_port = s.imap_port.toIntOrNull() ?: 993,
                imap_tls = s.imap_tls,
                smtp_host = s.smtp_host.trim(),
                smtp_port = s.smtp_port.toIntOrNull() ?: 587,
                smtp_tls = s.smtp_tls,
                username = s.username.trim(),
            )
        }.getOrNull()
    }

    /** Connects with the typed credentials and reads INBOX counts without saving. */
    fun test_connection() {
        val account = snapshot() ?: return
        _state.update { it.copy(testing = true, test_result = null, error = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val client = ImapClient(account, _state.value.password)
                    try {
                        client.test_connection().getOrThrow()
                    } finally {
                        client.close()
                    }
                }
            }
            _state.value = result.fold(
                onSuccess = { snap ->
                    _state.value.copy(
                        testing = false,
                        test_ok = true,
                        test_result = "${snap.exists} mensagens, ${snap.unseen} não lidas",
                    )
                },
                onFailure = { error ->
                    _state.value.copy(
                        testing = false,
                        test_ok = false,
                        test_result = when (error) {
                            is ImapFailure.Auth -> "Usuário ou senha recusados"
                            is ImapFailure.Connection -> "Não foi possível conectar: ${error.message}"
                            else -> "Falha: ${error.message}"
                        },
                    )
                },
            )
        }
    }

    fun sign_in() {
        val account = snapshot() ?: return
        val s = _state.value
        if (!s.can_submit) {
            _state.update { it.copy(error = "Preencha todos os campos") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(testing = true, error = null) }
            val verified = withContext(Dispatchers.IO) {
                runCatching {
                    val client = ImapClient(account, s.password)
                    try {
                        client.test_connection().getOrThrow()
                    } finally {
                        client.close()
                    }
                }
            }
            verified.fold(
                onSuccess = {
                    session.sign_in(account, s.password)
                    _state.update { it.copy(testing = false, signed_in = true) }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            testing = false,
                            error = if (error is ImapFailure.Auth) "Usuário ou senha recusados" else error.message,
                        )
                    }
                },
            )
        }
    }
}

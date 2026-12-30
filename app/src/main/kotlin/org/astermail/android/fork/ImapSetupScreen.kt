//
// Aster fork: IMAP account setup screen.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project and is licensed under the GNU Affero
// General Public License v3.0 (see LICENSE).
//

package org.astermail.android.fork

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.text.KeyboardOptions
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.imap.TlsMode

@Composable
fun ImapSetupScreen(
    on_signed_in: () -> Unit,
    on_back: () -> Unit,
    vm: ImapSetupViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.signed_in) {
        if (state.signed_in) on_signed_in()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Entrar no seu servidor de e-mail", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(4.dp))
        Text(
            "Conecte a caixa do seu próprio servidor por IMAP e SMTP. A senha fica só neste aparelho, protegida pelo Keystore do Android.",
            style = MaterialTheme.typography.bodyMedium,
        )

        AsterTextField(
            value = state.email,
            onValueChange = vm::on_email,
            label = "E-mail",
            keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Email),
        )
        AsterTextField(
            value = state.password,
            onValueChange = vm::on_password,
            label = "Senha",
            visual_transformation = PasswordVisualTransformation(),
            keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Password),
        )

        TextButton(onClick = vm::toggle_advanced) {
            Text(if (state.advanced_open) "Ocultar servidor" else "Configurar servidor")
        }

        if (state.advanced_open) {
            AsterTextField(
                value = state.imap_host,
                onValueChange = vm::on_imap_host,
                label = "Servidor IMAP",
                keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            AsterTextField(
                value = state.imap_port,
                onValueChange = vm::on_imap_port,
                label = "Porta IMAP",
                keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            TlsPicker("IMAP", state.imap_tls, vm::on_imap_tls)
            AsterTextField(
                value = state.smtp_host,
                onValueChange = vm::on_smtp_host,
                label = "Servidor SMTP",
                keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            AsterTextField(
                value = state.smtp_port,
                onValueChange = vm::on_smtp_port,
                label = "Porta SMTP",
                keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            TlsPicker("SMTP", state.smtp_tls, vm::on_smtp_tls)
            AsterTextField(
                value = state.username,
                onValueChange = vm::on_username,
                label = "Usuário",
            )
        }

        state.test_result?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.test_ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
        state.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        AsterButton(
            label = if (state.testing) "Testando…" else "Testar conexão",
            onClick = vm::test_connection,
            enabled = !state.testing && state.imap_host.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
        AsterButton(
            label = "Entrar",
            onClick = vm::sign_in,
            enabled = state.can_submit,
            is_loading = state.testing,
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = on_back, modifier = Modifier.fillMaxWidth()) {
            Text("Voltar")
        }
    }
}

@Composable
private fun TlsPicker(label: String, selected: TlsMode, on_select: (TlsMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$label · criptografia", style = MaterialTheme.typography.labelMedium)
        Column {
            TlsMode.entries.forEach { mode ->
                TextButton(onClick = { on_select(mode) }) {
                    Text(
                        (if (mode == selected) "● " else "○ ") + when (mode) {
                            TlsMode.implicit -> "Implicit TLS (993 / 465)"
                            TlsMode.starttls -> "STARTTLS (143 / 587)"
                            TlsMode.none -> "Sem TLS (não recomendado)"
                        },
                    )
                }
            }
        }
    }
}

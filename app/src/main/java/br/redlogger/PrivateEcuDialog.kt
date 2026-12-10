package br.redlogger

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.PasswordVisualTransformation

@Composable
internal fun PrivateEcuDialog(onClose: () -> Unit, download: (String, String) -> Unit) {
    var token by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose, title = { Text("Baixar base privada") }, text = {
        Column {
            Text("Use um token GitHub de acesso refinado com permissão Contents de leitura em $privateEcuRepository.")
            OutlinedTextField(token, { token = it }, label = { Text("Token GitHub") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(password, { password = it }, label = { Text("Senha diária") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                supportingText = { Text("Formato @AAAAMMDD, horário de Brasília") })
        }
    }, confirmButton = {
        Button(enabled = token.isNotBlank() && password.isNotBlank(), onClick = { download(token.trim(), password) }) {
            Text("Baixar")
        }
    }, dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } })
}

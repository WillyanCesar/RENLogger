package br.redlogger

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.PasswordVisualTransformation

@Composable
internal fun PrivateEcuDialog(onClose: () -> Unit, download: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose, title = { Text("Baixar base ECU") }, text = {
        OutlinedTextField(password, { password = it }, label = { Text("Senha") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
    }, confirmButton = {
        Button(enabled = password.isNotBlank(), onClick = { download(password) }) {
            Text("Baixar")
        }
    }, dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } })
}

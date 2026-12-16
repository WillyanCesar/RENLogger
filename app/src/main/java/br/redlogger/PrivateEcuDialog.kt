package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation

@Composable
internal fun PrivateEcuDialog(onClose: () -> Unit, download: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    LoggerDialog("Base de dados ECU", "Catálogo Renault DDT", "ECUs", onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
            OutlinedTextField(password, { password = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Senha de download") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation())
            Button(enabled = password.isNotBlank(), onClick = { download(password) }, modifier = Modifier.fillMaxWidth()) {
                Text("Baixar base ECU")
            }
        }
    }
}

package com.foodbuzz.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.Session
import kotlinx.coroutines.launch

/**
 * Email OTP login (Phase 0 shell).
 * Step 1: enter email -> request code (and show devCode box only in local dev).
 * Step 2: enter the 6-digit code from email -> session.
 */
@Composable
fun LoginScreen(appTitle: String, onLoginSuccess: (Session) -> Unit) {
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var devCodeHint by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var codeSent by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        Text(text = appTitle)
        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )

        if (codeSent) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter(Char::isDigit).take(6) },
                label = { Text("6-digit code from email") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
            devCodeHint?.let { hint ->
                Spacer(Modifier.height(8.dp))
                Text(text = "Dev mode code: $hint")
            }
        }

        Spacer(Modifier.height(16.dp))
        if (busy) {
            CircularProgressIndicator()
        } else {
            Button(
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            if (!codeSent) {
                                devCodeHint = ApiClient.requestOtp(email.trim())
                                codeSent = true
                            } else {
                                onLoginSuccess(ApiClient.verifyOtp(email.trim(), code.trim()))
                            }
                        } catch (e: Exception) {
                            error = e.message ?: "Something went wrong"
                        } finally {
                            busy = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = email.contains("@") && (!codeSent || code.length == 6),
            ) {
                Text(if (codeSent) "Verify & continue" else "Send code")
            }
        }

        error?.let { msg ->
            Spacer(Modifier.height(12.dp))
            Text(text = msg)
        }
    }
}

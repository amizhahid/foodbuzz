package com.foodbuzz.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.R

/**
 * Rider/partner delivery confirmation: the customer reads the 6-digit code
 * from their order details and the rider enters it here to mark the order
 * delivered. Shown only when the server flags the order as OTP-required.
 */
@Composable
internal fun DeliveryOtpDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        title = {
            Text(
                tr(R.string.msg_enter_delivery_code, "Enter delivery code"),
                fontWeight = FontWeight.ExtraBold,
                color = BuzzInk,
            )
        },
        text = {
            Column {
                Text(
                    tr(
                        R.string.msg_delivery_code_rider_hint,
                        "Ask the customer for the 6-digit code shown in their order details.",
                    ),
                    fontSize = 13.5.sp,
                    color = Color(0xFF4A4450),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit).take(6) },
                    label = { Text(tr(R.string.msg_delivery_code, "Delivery code")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = code.length == 6,
                onClick = { onConfirm(code) },
                colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
            ) {
                Text(
                    tr(R.string.msg_confirm_delivery, "Confirm delivery"),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel), fontWeight = FontWeight.Bold, color = Maroon)
            }
        },
    )
}

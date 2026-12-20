package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.R

@Composable
internal fun ChatComposer(
    input: String, onChange: (String) -> Unit, onSend: () -> Unit, sending: Boolean, limit: Int, enabled: Boolean,
) {
    var attach by remember { mutableStateOf(false) }
    var emoji by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue(input, TextRange(input.length))) }
    val value = if (field.text == input) field else TextFieldValue(input, TextRange(input.length))
    fun change(next: TextFieldValue) {
        field = next
        onChange(next.text)
    }
    fun insert(text: String) {
        val start = value.selection.min
        change(TextFieldValue(input.replaceRange(start, value.selection.max, text), TextRange(start + text.length)))
    }
    if (attach) {
        // Both APIs accept text only. Never send a local content:// URI.
        var link by remember { mutableStateOf("") }
        BuzzDialog(
            onDismissRequest = { attach = false },
            title = { Text(stringResource(R.string.attach)) },
            text = {
                OutlinedTextField(link, { link = it }, singleLine = true, label = { Text("https://…") })
            },
            confirmButton = {
                TextButton(
                    enabled = runCatching { java.net.URI(link.trim()).let { it.scheme == "https" && !it.host.isNullOrBlank() } }.getOrDefault(false),
                    onClick = { insert(" ${link.trim()} "); attach = false },
                ) { Text(stringResource(R.string.msg_insert)) }
            },
            dismissButton = { TextButton(onClick = { attach = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val style = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, color = BuzzInk)
    val tooLong = input.trim().length > limit
    Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 10.dp, vertical = 9.dp)) {
        if (tooLong) Text(stringResource(R.string.msg_message_exceeds_1_characters, limit), color = Maroon, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
            Row(
                Modifier.weight(1f).border(1.dp, Color(0xFFEADFE2), RoundedCornerShape(25.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { attach = true }, enabled = !sending) {
                    Icon(painterResource(R.drawable.ic_chat_attach), tr(R.string.msg_attach_a_link, "Attach a link"), tint = Maroon)
                }
                BasicTextField(
                    value = value, onValueChange = ::change, readOnly = sending,
                    modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                    textStyle = style, maxLines = 4, cursorBrush = SolidColor(Maroon),
                    decorationBox = { editor ->
                        Box {
                            if (input.isEmpty()) Text(stringResource(R.string.message_hint), style = style, color = BuzzSecondary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            editor()
                        }
                    },
                )
                Box {
                    IconButton(onClick = { emoji = true }, enabled = !sending) {
                        Icon(painterResource(R.drawable.ic_chat_smile), tr(R.string.msg_insert_emoji, "Insert emoji"), tint = Maroon)
                    }
                    DropdownMenu(expanded = emoji, onDismissRequest = { emoji = false }) {
                        listOf("👍", "😊", "❤️", "🙏", "😔", "🎉").chunked(3).forEach { group ->
                            Row {
                                group.forEach { symbol ->
                                    IconButton(onClick = { insert(symbol); emoji = false }) { Text(symbol, fontSize = 22.sp) }
                                }
                            }
                        }
                    }
                }
            }
            FilledIconButton(
                onClick = onSend, enabled = enabled && input.isNotBlank() && !sending && !tooLong,
                shape = CircleShape, modifier = Modifier.size(48.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Maroon, disabledContainerColor = Maroon),
            ) {
                if (sending) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(painterResource(R.drawable.ic_chat_send), stringResource(R.string.send_message), tint = Color.White)
            }
        }
    }
}

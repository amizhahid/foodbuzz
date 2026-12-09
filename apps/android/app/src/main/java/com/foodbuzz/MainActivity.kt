package com.foodbuzz

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.foodbuzz.data.AuthApi
import com.foodbuzz.data.Session
import com.foodbuzz.ui.LoginScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isRider = packageName.endsWith(".rider")
        val appTitle = if (isRider) "FoodBuzz Rider" else "FoodBuzz"
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var session by remember { mutableStateOf<Session?>(null) }
                    val current = session
                    if (current == null) {
                        LoginScreen(appTitle = appTitle, onLoginSuccess = { session = it })
                    } else {
                        HomePlaceholder(session = current, isRider = isRider)
                    }
                }
            }
        }
    }
}

/** Phase 0 placeholder home: proves login + API connectivity. Real feeds land in Phase 1. */
@Composable
private fun HomePlaceholder(session: Session, isRider: Boolean) {
    var names by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(modifier = Modifier.padding(24.dp)) {
        Text(if (isRider) "Rider home (Phase 0)" else "FoodBuzz home (Phase 0)")
        Spacer(Modifier.height(8.dp))
        Text("Signed in as ${session.email} (${session.role})")
        Spacer(Modifier.height(16.dp))
        Button(onClick = {
            scope.launch {
                status = "Loading restaurants…"
                try {
                    names = AuthApi.fetchRestaurantNames()
                    status = if (names.isEmpty()) "No restaurants yet — run the seed." else "Connected to API ✓"
                } catch (e: Exception) {
                    status = "Error: ${e.message}"
                }
            }
        }) {
            Text("Test API connection")
        }
        Spacer(Modifier.height(12.dp))
        Text(status)
        names.forEach { name ->
            Spacer(Modifier.height(6.dp))
            Text("• $name")
        }
    }
}

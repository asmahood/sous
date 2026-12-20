package com.asmahood.sous.ai.chatgpt

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.asmahood.sous.ui.theme.SousTheme

/**
 * Debug builds only (#340 spike): Sign in with ChatGPT through a Custom Tab and a loopback
 * listener, then one streamed Responses call.
 * ```
 * adb shell am start -n <package>/com.asmahood.sous.ai.chatgpt.ChatGptSpikeActivity
 * ```
 * Never shows tokens, codes, email or account details.
 */
class ChatGptSpikeActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val session = SpikeSession.get(this)
        setContent {
            SousTheme {
                SpikeScreen(
                    session = session,
                    onSignIn = { open(session.startSignIn(useService = true)) },
                    onSelfTest = { service -> open(session.startSelfTest(service)) },
                )
            }
        }
    }

    private fun open(url: String) {
        CustomTabsIntent.Builder().build().launchUrl(this, Uri.parse(url))
    }
}

@Composable
private fun SpikeScreen(session: SpikeSession, onSignIn: () -> Unit, onSelfTest: (Boolean) -> Unit) {
    val state by session.state.collectAsState()
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("ChatGPT sign-in spike", style = MaterialTheme.typography.headlineSmall)
            Text(
                when {
                    state.listeningPort != null -> "Listening on 127.0.0.1:${state.listeningPort}"
                    state.busy -> "Working…"
                    state.signedIn -> "Signed in (tokens in memory only)"
                    else -> "Signed out"
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSignIn, enabled = !state.busy) { Text("Continue with ChatGPT") }
                if (state.signedIn) {
                    OutlinedButton(onClick = session::testCall, enabled = !state.busy) { Text("Send test call") }
                    OutlinedButton(onClick = session::refresh, enabled = !state.busy) { Text("Refresh tokens") }
                    OutlinedButton(onClick = session::signOut, enabled = !state.busy) { Text("Sign out (revoke)") }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onSelfTest(true) }, enabled = !state.busy) { Text("Self-test with service") }
                OutlinedButton(onClick = { onSelfTest(false) }, enabled = !state.busy) { Text("Self-test no service") }
                if (state.listeningPort != null) OutlinedButton(onClick = session::cancel) { Text("Cancel") }
            }
            if (state.model != null || state.answer.isNotEmpty()) {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Model: ${state.model ?: "…"}", style = MaterialTheme.typography.labelLarge)
                        Text(state.answer.ifEmpty { "…" }, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Text("Log", style = MaterialTheme.typography.titleMedium)
            state.log.asReversed().forEach { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

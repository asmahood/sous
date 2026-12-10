package com.asmahood.sous.ui.digest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.R
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.notifications.digest.DigestLine
import com.asmahood.sous.notifications.digest.digestLines
import com.asmahood.sous.notifications.digest.text
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Today's digest lines, from the shared kitchen state; null until it has loaded. */
@HiltViewModel
class DigestViewModel @Inject constructor(kitchenState: KitchenStateRepository) : ViewModel() {
    val lines: StateFlow<List<DigestLine>?> =
        kitchenState.state
            .map { it?.digestLines() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/**
 * The digest screen the notification and the Today digest card open (#52 AC6). For now it lists
 * the digest's lines; #213 replaces it with the items and their quick actions.
 */
@Composable
fun DigestScreen(onBack: () -> Unit, viewModel: DigestViewModel = hiltViewModel()) {
    val lines by viewModel.lines.collectAsStateWithLifecycle()
    DigestScreen(lines, onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DigestScreen(lines: List<DigestLine>?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.digest_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when {
            lines == null -> Box(contentModifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            lines.isEmpty() -> Box(contentModifier.padding(16.dp)) {
                Text(stringResource(R.string.digest_screen_empty), style = MaterialTheme.typography.bodyLarge)
            }
            else -> {
                val resources = LocalResources.current
                Column(contentModifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    lines.forEach { Text(it.text(resources), style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
    }
}

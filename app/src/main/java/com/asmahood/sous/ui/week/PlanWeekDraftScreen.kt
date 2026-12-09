package com.asmahood.sous.ui.week

import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.data.week.PlanMyWeekRepository
import com.asmahood.sous.data.week.WeekDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

/** The Plan my week draft (#37): the shared draft, null until built. */
@HiltViewModel
class PlanWeekDraftViewModel @Inject constructor(planMyWeek: PlanMyWeekRepository) : ViewModel() {
    val draft: StateFlow<WeekDraft?> = planMyWeek.draft
}

/** The Plan my week draft, full screen: a placeholder showing the draft is ready. */
@Composable
fun PlanWeekDraftScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlanWeekDraftViewModel = hiltViewModel(),
) {
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    PlanWeekDraftScreen(draft, onBack, modifier)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanWeekDraftScreen(draft: WeekDraft?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.plan_week_draft_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding).padding(16.dp), contentAlignment = Alignment.Center) {
            if (draft == null) {
                CircularProgressIndicator()
            } else {
                val count = draft.sessions.size
                Text(pluralStringResource(R.plurals.plan_week_draft_ready, count, count), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

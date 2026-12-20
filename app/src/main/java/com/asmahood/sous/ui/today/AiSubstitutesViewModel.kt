package com.asmahood.sous.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Whether AI can suggest substitutes now, so Almost cards offer Ask for a substitute (#50 AC1). */
@HiltViewModel
class AiSubstitutesViewModel @Inject constructor(router: AiRouter) : ViewModel() {

    val available: StateFlow<Boolean> =
        router.availability(AiTask.SUBSTITUTES)
            .map { it == AiAvailability.Available }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

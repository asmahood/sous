package com.asmahood.sous.ui.setup

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.setup.SetupRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The first-launch welcome. Setting up goes through bulk add, which completes setup when it saves. */
@HiltViewModel
class SetupViewModel @Inject constructor(private val setup: SetupRepository) : ViewModel() {

    private val _state = MutableStateFlow(SetupUiState())
    val state: StateFlow<SetupUiState> = _state.asStateFlow()

    /**
     * Marks setup completed, then sets [SetupUiState.isSkipped]: the screen leaves only once the
     * setting is written, since leaving clears this view model.
     */
    fun skip() {
        if (_state.value.isSkipping || _state.value.isSkipped) return
        _state.value = SetupUiState(isSkipping = true)
        viewModelScope.launch {
            try {
                setup.completeSetup()
            } catch (e: IOException) {
                // Still let the user in; the welcome is offered again next launch.
                Log.e(TAG, "Couldn't save that setup was skipped", e)
            }
            _state.value = SetupUiState(isSkipped = true)
        }
    }

    private companion object {
        const val TAG = "SetupViewModel"
    }
}

data class SetupUiState(val isSkipping: Boolean = false, val isSkipped: Boolean = false)

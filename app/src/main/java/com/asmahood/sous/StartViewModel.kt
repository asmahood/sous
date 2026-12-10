package com.asmahood.sous

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.setup.SetupRepository
import com.asmahood.sous.ui.navigation.Setup
import com.asmahood.sous.ui.navigation.TodayGraph
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Decides where the app opens, once per activity (kept across rotation): the first-launch
 * welcome ([Setup]) until setup is completed or skipped, otherwise Today.
 */
@HiltViewModel
class StartViewModel @Inject constructor(setup: SetupRepository) : ViewModel() {

    private val _startDestination = MutableStateFlow<Any?>(null)

    /** Null while deciding; then [Setup] or [TodayGraph]. */
    val startDestination: StateFlow<Any?> = _startDestination.asStateFlow()

    /**
     * Whether Today has shown its first content (its load gate opened); the launch splash waits
     * for it. Kept here so a recreated activity doesn't wait again.
     */
    @Volatile
    var todayReady: Boolean = false
        private set

    fun onTodayReady() {
        todayReady = true
    }

    init {
        viewModelScope.launch {
            _startDestination.value = try {
                if (setup.needsSetup()) Setup else TodayGraph
            } catch (e: SQLiteException) {
                // Open normally rather than not at all; the welcome is only an offer.
                Log.e(TAG, "Couldn't check for first launch", e)
                TodayGraph
            }
        }
    }

    private companion object {
        const val TAG = "StartViewModel"
    }
}

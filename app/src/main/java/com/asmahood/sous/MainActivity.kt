package com.asmahood.sous

import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.ui.navigation.SousNavHost
import com.asmahood.sous.ui.theme.SousTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val startViewModel: StartViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        holdFirstFrameUntilStartIsKnown()
        setContent {
            val startDestination by startViewModel.startDestination.collectAsStateWithLifecycle()
            SousTheme {
                startDestination?.let { SousNavHost(startDestination = it) }
            }
        }
    }

    /**
     * Keeps the system splash up until [StartViewModel] has decided between the welcome and Today,
     * so neither flashes first. A pre-draw listener that returns false skips the frame and asks
     * again on the next one.
     */
    private fun holdFirstFrameUntilStartIsKnown() {
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (startViewModel.startDestination.value == null) return false
                    content.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
            },
        )
    }
}

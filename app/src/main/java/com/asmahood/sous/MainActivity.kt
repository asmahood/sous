package com.asmahood.sous

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.notifications.digest.opensDigest
import com.asmahood.sous.ui.navigation.SousNavHost
import com.asmahood.sous.ui.theme.SousTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val startViewModel: StartViewModel by viewModels()

    /**
     * True while a tap on the digest notification waits to open the digest screen. Read from the
     * launching intent only on first creation, so a recreated activity doesn't open it again.
     */
    private var openDigest by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        holdFirstFrameUntilStartIsKnown()
        if (savedInstanceState == null && intent.opensDigest()) openDigest = true
        setContent {
            val startDestination by startViewModel.startDestination.collectAsStateWithLifecycle()
            SousTheme {
                startDestination?.let {
                    SousNavHost(
                        startDestination = it,
                        openDigest = openDigest,
                        onDigestOpened = { openDigest = false },
                    )
                }
            }
        }
    }

    /** The digest notification tapped while the app is open: the digest screen opens over the current one. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.opensDigest()) openDigest = true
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

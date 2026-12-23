package com.asmahood.sous

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.data.cook.CookSessionStore
import com.asmahood.sous.data.cook.sessionKey
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.notifications.digest.opensDigest
import com.asmahood.sous.notifications.reminder.cookModeOpenTab
import com.asmahood.sous.notifications.nudge.opensPlanWeek
import com.asmahood.sous.notifications.timer.CookTimerTarget
import com.asmahood.sous.notifications.timer.cookModeTarget
import com.asmahood.sous.ui.navigation.SousNavHost
import com.asmahood.sous.ui.theme.SousTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val startViewModel: StartViewModel by viewModels()

    @Inject
    lateinit var cookSessions: CookSessionStore

    @Inject
    @ApplicationScope
    lateinit var appScope: CoroutineScope

    /**
     * True while a tap on the digest notification waits to open the digest screen. Read from the
     * launching intent only on first creation, so a recreated activity doesn't open it again.
     */
    private var openDigest by mutableStateOf(false)

    /** Like [openDigest], for a tap on the weekly nudge: Plan my week's setup opens (#53 AC2). */
    private var openPlanWeek by mutableStateOf(false)

    /** Like [openDigest], for a tap on a cook timer's notification: its cook mode opens. */
    private var openCookMode by mutableStateOf<CookTimerTarget?>(null)

    /**
     * Text shared to Sous, waiting to open the import (#16 AC1); held while first-launch setup
     * is in progress. Kept across recreation until it opens, so a rotation during setup doesn't
     * drop it.
     */
    private var openImport by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A relaunch from Recents replays the intent that first started the task: not a new tap.
        val tapped = savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        if (tapped && intent.opensDigest()) openDigest = true
        if (tapped && intent.opensPlanWeek()) openPlanWeek = true
        if (tapped) openCookMode = intent.openedCookMode()
        openImport = if (tapped) intent.sharedText() else savedInstanceState?.getString(KEY_OPEN_IMPORT)
        holdSplashUntilFirstScreenIsReady(
            splash,
            // A restored back stack, or the digest, Plan my week, cook mode or an import opening on top: Today may never show first.
            waitForToday = savedInstanceState == null && !openDigest && !openPlanWeek && openCookMode == null && openImport == null,
        )
        setContent {
            val startDestination by startViewModel.startDestination.collectAsStateWithLifecycle()
            SousTheme {
                startDestination?.let {
                    SousNavHost(
                        startDestination = it,
                        openDigest = openDigest,
                        onDigestOpened = { openDigest = false },
                        openPlanWeek = openPlanWeek,
                        onPlanWeekOpened = { openPlanWeek = false },
                        openCookMode = openCookMode,
                        onCookModeOpened = { openCookMode = null },
                        openImport = openImport,
                        onImportOpened = { openImport = null },
                        onTodayReady = startViewModel::onTodayReady,
                    )
                }
            }
        }
    }

    /**
     * The digest, weekly nudge or a cook timer's notification tapped, or a page shared, while the
     * app is open: the digest screen, Plan my week, the timer's cook mode or the import opens over
     * the current one.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.opensDigest()) openDigest = true
        if (intent.opensPlanWeek()) openPlanWeek = true
        intent.openedCookMode()?.let { openCookMode = it }
        intent.sharedText()?.let { openImport = it }
    }

    /**
     * The cook mode a timer's or reminder's tap opens. A reminder's (#395) also asks its cook session
     * to show the reminder's dish, which cook mode picks up whether it's opening or already open.
     */
    private fun Intent.openedCookMode(): CookTimerTarget? {
        val target = cookModeTarget() ?: return null
        cookModeOpenTab()?.let { tab ->
            appScope.launch { cookSessions.update(target.sessionKey()) { it?.copy(openTab = tab) } }
        }
        return target
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        openImport?.let { outState.putString(KEY_OPEN_IMPORT, it) }
    }

    /**
     * Keeps the splash up until the first screen has something to show: [StartViewModel] has
     * decided between the welcome and Today, and, for Today, its load gate has opened (see
     * [SplashGate]), so neither the wrong screen nor Today's spinner flashes first.
     */
    private fun holdSplashUntilFirstScreenIsReady(splash: SplashScreen, waitForToday: Boolean) {
        val createdAt = SystemClock.uptimeMillis()
        splash.setKeepOnScreenCondition {
            SplashGate.keepOnScreen(
                start = startViewModel.startDestination.value,
                todayReady = startViewModel.todayReady,
                waitForToday = waitForToday,
                elapsedMs = SystemClock.uptimeMillis() - createdAt,
            )
        }
    }

    private companion object {
        const val KEY_OPEN_IMPORT = "openImport"
    }
}

/**
 * The text of a page shared to Sous: the trimmed [Intent.EXTRA_TEXT] of an [Intent.ACTION_SEND]
 * of `text/plain`, as Chrome sends (`Title\nhttps://…`). Null for any other intent, or blank text.
 */
internal fun Intent.sharedText(): String? {
    if (action != Intent.ACTION_SEND || type?.startsWith("text/plain") != true) return null
    return getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }
}

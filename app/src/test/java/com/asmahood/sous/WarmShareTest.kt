package com.asmahood.sous

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.di.HiltTestDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/**
 * A page shared to Sous while it's already open opens the import (#16 AC1, #324): the share
 * reaches the running [MainActivity] rather than being dropped.
 */
@HiltAndroidTest
@RunWith(SousTestRunner::class)
@Config(application = HiltTestApplication::class)
class WarmShareTest {

    @get:Rule(order = 0)
    val dispatcherRule = HiltTestDispatcherRule()

    @get:Rule(order = 1)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 2)
    val composeRule = createEmptyComposeRule(effectContext = dispatcherRule.dispatcher)

    @Inject
    lateinit var settings: SettingsRepository

    private val context: Context = ApplicationProvider.getApplicationContext()

    private var controller: ActivityController<MainActivity>? = null

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
    }

    /** Runs [block] on the test clock, which the Compose rule drives while it waits. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun onClock(block: suspend CoroutineScope.() -> Unit) {
        val result = CoroutineScope(dispatcherRule.dispatcher).async(block = block)
        composeRule.waitUntil(timeoutMillis = 5_000) { result.isCompleted }
        result.getCompleted()
    }

    private fun waitForNode(matcher: SemanticsMatcher) = composeRule.waitUntil(timeoutMillis = 5_000) {
        composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    private fun share(text: String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)

    @Test
    fun `main activity is single top, so a share while the app is open reaches it`() {
        val info = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        // With the default mode, Android drops a share sent to a task a share started (#324).
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TOP, info.launchMode)
    }

    @Test
    fun `a share delivered to the running app opens the import over Today`() {
        onClock { settings.setSetupCompleted(true) }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(context, MainActivity::class.java)
        controller = Robolectric.buildActivity(MainActivity::class.java, launcher).setup()
        waitForNode(hasText(context.getString(R.string.tab_today)) and isSelectable())

        controller!!.newIntent(share("Tomato soup"))

        waitForNode(hasText(context.getString(R.string.import_recipe_title)) and isHeading())
    }
}

package com.asmahood.sous.testing

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.android.AndroidEntryPoint
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import org.robolectric.Shadows.shadowOf

/**
 * An empty Hilt entry point for Compose tests: Hilt ViewModels resolve, and the test sets the only
 * content with `composeRule.setContent`. (Swapping MainActivity's content instead only takes effect
 * on a later recomposition, so the test can briefly drive the app's own content.)
 *
 * It isn't in any manifest, so apply [registerHiltTestActivity] before the rule that launches it.
 */
@AndroidEntryPoint
class HiltTestActivity : ComponentActivity()

/** Registers [HiltTestActivity] with Robolectric's package manager so it can be launched. */
fun registerHiltTestActivity(): TestRule = TestRule { base, _ ->
    object : Statement() {
        override fun evaluate() {
            val context: Context = ApplicationProvider.getApplicationContext()
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context, HiltTestActivity::class.java))
            base.evaluate()
        }
    }
}

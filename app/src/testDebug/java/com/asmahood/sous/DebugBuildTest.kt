package com.asmahood.sous

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Debug builds must install beside the real app, never over it. */
@RunWith(RobolectricTestRunner::class)
class DebugBuildTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `debug build uses the dev application id`() {
        assertEquals("com.asmahood.sous.debug", context.packageName)
    }

    @Test
    fun `debug build is labelled Sous Dev`() {
        assertEquals("Sous Dev", context.getString(R.string.app_name))
    }
}

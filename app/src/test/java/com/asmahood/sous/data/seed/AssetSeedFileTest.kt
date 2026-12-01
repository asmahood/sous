package com.asmahood.sous.data.seed

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AssetSeedFileTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun setInstallTime(time: Long) {
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).lastUpdateTime = time
    }

    @Test
    fun `copies the asset once per install`() {
        setInstallTime(1_000)
        val first = AssetSeedFile(context)()
        val again = AssetSeedFile(context)()

        assertEquals(first, again)
        assertEquals(context.assets.open(AssetSeedFile.ASSET_PATH).use { it.readBytes().size }.toLong(), first.length())
    }

    @Test
    fun `an update gets a fresh copy even if its install time is earlier`() {
        setInstallTime(5_000)
        val before = AssetSeedFile(context)()

        // The clock went backwards between the first copy and the update.
        setInstallTime(4_000)
        val after = AssetSeedFile(context)()

        assertNotEquals(before, after)
        assertTrue(after.isFile)
        assertFalse(before.exists())
    }
}

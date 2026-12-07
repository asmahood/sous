package com.asmahood.sous

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.dao.IngredientDao
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.OfflineInventoryRepository
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.data.settings.SettingsRepository
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Clock
import javax.inject.Inject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Verifies the singleton graph builds and the Hilt entry points are wired. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class HiltGraphTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var clock: Clock

    @Inject
    lateinit var sameClock: Clock

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var sameSettingsRepository: SettingsRepository

    @Inject
    lateinit var inventoryRepository: InventoryRepository

    @Inject
    lateinit var sameInventoryRepository: InventoryRepository

    @Inject
    lateinit var database: SousDatabase

    @Inject
    lateinit var ingredientDao: IngredientDao

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun `clock is a singleton`() {
        assertSame(clock, sameClock)
    }

    @Test
    fun `settings repository is a datastore-backed singleton`() {
        assertTrue(settingsRepository is OfflineSettingsRepository)
        assertSame(settingsRepository, sameSettingsRepository)
    }

    @Test
    fun `inventory repository is a room-backed singleton`() {
        assertTrue(inventoryRepository is OfflineInventoryRepository)
        assertSame(inventoryRepository, sameInventoryRepository)
    }

    @Test
    fun `database provides its daos`() {
        assertSame(database.ingredientDao(), ingredientDao)
    }

    @Test
    fun `main activity is a hilt entry point`() {
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            assertNotNull(controller.setup().get())
        }
    }
}

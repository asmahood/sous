package com.asmahood.sous.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.dao.CategoryDao
import com.asmahood.sous.data.db.dao.CuisineDao
import com.asmahood.sous.data.db.dao.IngredientAliasDao
import com.asmahood.sous.data.db.dao.IngredientDao
import com.asmahood.sous.data.db.dao.IngredientNutritionDao
import com.asmahood.sous.data.db.dao.IngredientSearchDao
import com.asmahood.sous.data.db.dao.IngredientUnitDao
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.seed.AssetSeedFile
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.data.setup.UserDataDao
import com.asmahood.sous.data.substitution.SubstitutionDao
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * In every Hilt test, the app's threads are the test's clock: the default and IO dispatchers, the
 * application scope, Room, the settings store and the digest and nudge stores
 * ([TestNotificationStoresModule]) all run on the dispatcher [HiltTestDispatcherRule] installs.
 * Pass that dispatcher to the Compose rule as its `effectContext`, so composition, view models and
 * the data layer share one scheduler (docs/TESTING.md rules 2, 4 and 5).
 *
 * A Hilt test without the rule gets a fresh dispatcher that nothing drives: its app work never runs.
 */
@Module
@TestInstallIn(
    components = [SingletonComponent::class],
    replaces = [CoroutinesModule::class, DatabaseModule::class, DataStoreModule::class],
)
object TestCoroutinesModule {

    /** Captured once per test's component, so an earlier test's leftover work stays on its own clock. */
    @Provides
    @Singleton
    fun provideTestDispatcher(): TestDispatcher = HiltTestDispatcherRule.current ?: StandardTestDispatcher()

    @Provides
    @DefaultDispatcher
    fun provideDefaultDispatcher(dispatcher: TestDispatcher): CoroutineDispatcher = dispatcher

    @Provides
    @IoDispatcher
    fun provideIoDispatcher(dispatcher: TestDispatcher): CoroutineDispatcher = dispatcher

    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(dispatcher: TestDispatcher): CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)

    @Provides
    @Singleton
    fun provideDatabase(dispatcher: TestDispatcher): SousDatabase = inMemoryDatabase(dispatcher)

    @Provides
    fun provideCategoryDao(db: SousDatabase): CategoryDao = db.categoryDao()

    @Provides
    fun provideIngredientDao(db: SousDatabase): IngredientDao = db.ingredientDao()

    @Provides
    fun provideIngredientAliasDao(db: SousDatabase): IngredientAliasDao = db.ingredientAliasDao()

    @Provides
    fun provideIngredientUnitDao(db: SousDatabase): IngredientUnitDao = db.ingredientUnitDao()

    @Provides
    fun provideIngredientNutritionDao(db: SousDatabase): IngredientNutritionDao = db.ingredientNutritionDao()

    @Provides
    fun provideIngredientSearchDao(db: SousDatabase): IngredientSearchDao = db.ingredientSearchDao()

    @Provides
    fun provideCuisineDao(db: SousDatabase): CuisineDao = db.cuisineDao()

    @Provides
    fun provideUserDataDao(db: SousDatabase): UserDataDao = db.userDataDao()

    @Provides
    fun provideSubstitutionDao(db: SousDatabase): SubstitutionDao = db.substitutionDao()

    @Provides
    @Singleton
    fun provideSeedDatabase(@ApplicationContext context: Context): SeedDatabase = SeedDatabase(AssetSeedFile(context))

    @Provides
    @Singleton
    fun provideSettingsDataStore(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        scope = scope,
        produceFile = { context.preferencesDataStoreFile("settings") },
    )
}

/**
 * Puts the app's threads in a Hilt test on [dispatcher] (see [TestCoroutinesModule]) and sets it as
 * Main. Apply it before the Hilt rule builds the graph, and give the same dispatcher to the Compose
 * rule:
 * ```kotlin
 * @get:Rule(order = 0) val dispatcherRule = HiltTestDispatcherRule()
 * @get:Rule(order = 1) val hiltRule = HiltAndroidRule(this)
 * @get:Rule(order = 2) val composeRule = createAndroidComposeRule<HiltTestActivity>(effectContext = dispatcherRule.dispatcher)
 * ```
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HiltTestDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
        current = dispatcher
    }

    override fun finished(description: Description) {
        current = null
        Dispatchers.resetMain()
    }

    companion object {
        @Volatile
        internal var current: TestDispatcher? = null
    }
}

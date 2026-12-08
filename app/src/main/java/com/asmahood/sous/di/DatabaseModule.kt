package com.asmahood.sous.di

import android.content.Context
import androidx.room.Room
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.dao.CategoryDao
import com.asmahood.sous.data.db.migration.ALL_MIGRATIONS
import com.asmahood.sous.data.db.dao.CuisineDao
import com.asmahood.sous.data.db.dao.IngredientAliasDao
import com.asmahood.sous.data.db.dao.IngredientDao
import com.asmahood.sous.data.db.dao.IngredientNutritionDao
import com.asmahood.sous.data.db.dao.IngredientSearchDao
import com.asmahood.sous.data.db.dao.IngredientUnitDao
import com.asmahood.sous.data.seed.AssetSeedFile
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.data.setup.UserDataDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Provides the Room database, its DAOs, and the bundled seed. */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): SousDatabase =
        Room.databaseBuilder(context, SousDatabase::class.java, SousDatabase.NAME)
            .addMigrations(*ALL_MIGRATIONS)
            // Pre-release only: remove before 0.6.0 and ship real migrations from then on.
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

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
    @Singleton
    fun provideSeedDatabase(@ApplicationContext context: Context): SeedDatabase =
        SeedDatabase(AssetSeedFile(context))
}

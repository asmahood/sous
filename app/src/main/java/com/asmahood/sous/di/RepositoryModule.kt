package com.asmahood.sous.di

import com.asmahood.sous.data.backup.Exporter
import com.asmahood.sous.data.backup.Importer
import com.asmahood.sous.data.backup.RoomExporter
import com.asmahood.sous.data.backup.RoomImporter
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.OfflineCatalogRepository
import com.asmahood.sous.data.cook.CookRepository
import com.asmahood.sous.data.cook.OfflineCookRepository
import com.asmahood.sous.data.grocery.GroceryRepository
import com.asmahood.sous.data.grocery.OfflineGroceryRepository
import com.asmahood.sous.data.grocery.OfflinePutAwayRepository
import com.asmahood.sous.data.grocery.PutAwayRepository
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.kitchen.ClockDayTicker
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.kitchen.OfflineKitchenStateRepository
import com.asmahood.sous.data.note.CookNoteRepository
import com.asmahood.sous.data.note.OfflineCookNoteRepository
import com.asmahood.sous.data.nutrition.NutritionRepository
import com.asmahood.sous.data.nutrition.OfflineNutritionRepository
import com.asmahood.sous.data.inventory.OfflineInventoryRepository
import com.asmahood.sous.data.plan.DayRollover
import com.asmahood.sous.data.plan.OfflineDayRollover
import com.asmahood.sous.data.plan.OfflinePlanRepository
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.rating.OfflineRatingRepository
import com.asmahood.sous.data.rating.RatingRepository
import com.asmahood.sous.data.recipe.FileRecipePhotos
import com.asmahood.sous.data.recipe.OfflineRecipeRepository
import com.asmahood.sous.data.recipe.RecipePhotos
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.data.stats.OfflineStatsRepository
import com.asmahood.sous.data.stats.StatsRepository
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.data.setup.OfflineSetupRepository
import com.asmahood.sous.data.setup.SetupRepository
import com.asmahood.sous.data.substitution.OfflineSubstitutionRepository
import com.asmahood.sous.data.substitution.SubstitutionRepository
import com.asmahood.sous.data.week.OfflinePlanMyWeekRepository
import com.asmahood.sous.data.web.HttpsPageFetcher
import com.asmahood.sous.data.web.PageFetcher
import com.asmahood.sous.data.week.PlanMyWeekRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Binds each `XRepository` interface to its `OfflineXRepository` implementation. */
@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    abstract fun bindCatalogRepository(impl: OfflineCatalogRepository): CatalogRepository

    @Binds
    abstract fun bindSettingsRepository(impl: OfflineSettingsRepository): SettingsRepository

    @Binds
    abstract fun bindRecipeRepository(impl: OfflineRecipeRepository): RecipeRepository

    @Binds
    abstract fun bindRecipePhotos(impl: FileRecipePhotos): RecipePhotos

    @Binds
    abstract fun bindPageFetcher(impl: HttpsPageFetcher): PageFetcher

    @Binds
    abstract fun bindTagRepository(impl: OfflineTagRepository): TagRepository

    @Binds
    abstract fun bindInventoryRepository(impl: OfflineInventoryRepository): InventoryRepository

    @Binds
    abstract fun bindKitchenStateRepository(impl: OfflineKitchenStateRepository): KitchenStateRepository

    @Binds
    abstract fun bindCookRepository(impl: OfflineCookRepository): CookRepository

    @Binds
    abstract fun bindPlanRepository(impl: OfflinePlanRepository): PlanRepository

    @Binds
    abstract fun bindDayRollover(impl: OfflineDayRollover): DayRollover

    @Binds
    abstract fun bindRatingRepository(impl: OfflineRatingRepository): RatingRepository

    @Binds
    abstract fun bindCookNoteRepository(impl: OfflineCookNoteRepository): CookNoteRepository

    @Binds
    abstract fun bindDayTicker(impl: ClockDayTicker): DayTicker

    @Binds
    abstract fun bindSetupRepository(impl: OfflineSetupRepository): SetupRepository

    @Binds
    abstract fun bindPlanMyWeekRepository(impl: OfflinePlanMyWeekRepository): PlanMyWeekRepository

    @Binds
    abstract fun bindGroceryRepository(impl: OfflineGroceryRepository): GroceryRepository

    @Binds
    abstract fun bindPutAwayRepository(impl: OfflinePutAwayRepository): PutAwayRepository

    @Binds
    abstract fun bindSubstitutionRepository(impl: OfflineSubstitutionRepository): SubstitutionRepository

    @Binds
    abstract fun bindNutritionRepository(impl: OfflineNutritionRepository): NutritionRepository

    @Binds
    abstract fun bindStatsRepository(impl: OfflineStatsRepository): StatsRepository

    @Binds
    abstract fun bindExporter(impl: RoomExporter): Exporter

    @Binds
    abstract fun bindImporter(impl: RoomImporter): Importer
}

package com.asmahood.sous.data.backup

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryDismissalEntity
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.data.db.entity.TagEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.ZipFile
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
class ExporterTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db: SousDatabase = inMemoryDatabase(dispatcher)
    private val exportedAt = Instant.parse("2026-12-19T20:00:00Z")
    private val clock = Clock.fixed(exportedAt, ZoneOffset.UTC)
    private val photosDir = File(context.filesDir, "photos")

    private val t1 = Instant.parse("2026-11-30T17:05:00.123Z")
    private val t2 = Instant.parse("2026-12-01T08:00:00Z")
    private val day = LocalDate.of(2026, 12, 2)

    private val curryPhoto = File(photosDir, "3f2a.jpg")
    private val curryPhotoBytes = byteArrayOf(-1, -40, -1, 1, 2, 3, 4)

    // A kitchen with at least one row in every table, each list in primary key order.

    private val categories = listOf(
        CategoryEntity(1, "Produce", 0, TrackingMode.EXACT, BaseUnit.GRAM, Location.FRIDGE, 3, 7, 90),
        CategoryEntity(2, "Spices", 1, TrackingMode.LEVEL, BaseUnit.EACH, Location.PANTRY, null, null, null),
    )
    private val ingredients = listOf(
        IngredientEntity(
            id = 10, name = "Chicken thigh", categoryId = 1, trackingMode = TrackingMode.EXACT,
            baseUnit = BaseUnit.GRAM, eachUnitName = "thigh", usualLocation = Location.FRIDGE, pantryDays = 1,
            fridgeDays = 2, freezerDays = 270, openedDays = 1, openedLocation = Location.FRIDGE, neverExpires = false,
            shelfLifeSource = ShelfLifeSource.FOODKEEPER, protein = Protein.CHICKEN, keepStockedMin = 500.5,
            seedKey = "chicken_thigh", userModified = true,
        ),
        IngredientEntity(
            id = 11, name = "Salt", categoryId = 2, trackingMode = TrackingMode.LEVEL, baseUnit = BaseUnit.GRAM,
            eachUnitName = null, usualLocation = Location.PANTRY, pantryDays = null, fridgeDays = null,
            freezerDays = null, openedDays = null, openedLocation = null, neverExpires = true,
            shelfLifeSource = ShelfLifeSource.HEALTH_CANADA, protein = null, keepStockedMin = null, seedKey = null,
            userModified = false,
        ),
    )
    private val aliases = listOf(IngredientAliasEntity(1, 10, "chicken thigh", true), IngredientAliasEntity(2, 11, "sel", false))
    private val units = listOf(IngredientUnitEntity(1, 10, "thigh", 120.25, true))
    private val nutrition = listOf(
        IngredientNutritionEntity(
            10, 1234, "Chicken, thigh", 100.0, 177.0, 9.0, 2.5, 90.0, 80.0, 0.0, 0.0, 0.0, 22.0, 250.0, 10.0, 1.1,
            NutritionSource.SEED,
        ),
    )
    private val substitutions = listOf(
        SubstitutionEntity(1, 10, 1.0, "cup", true, "Works in curries", SubstitutionSource.SEED, "sub_1", false),
    )
    private val substitutionParts = listOf(SubstitutionPartEntity(1, 1, 11, 0.75, "tsp"))
    private val recipes = listOf(
        RecipeEntity(
            id = 100, name = "Chicken curry", type = RecipeType.MAIN, servings = 4, prepMinutes = 15, cookMinutes = 70,
            photoPath = curryPhoto.path, mainProtein = Protein.CHICKEN, leftoversKeepDays = 3,
            freezesWell = true, seasoning = Seasoning.MARINATED, marinateMinHours = 2.0, marinateMaxHours = 12.5,
            source = RecipeSource.URL, sourceUrl = "https://example.com/curry", createdAt = t1, updatedAt = t2,
        ),
        RecipeEntity(
            id = 101, name = "Dry rub", type = RecipeType.SPICE_RUB, servings = 1, prepMinutes = null,
            cookMinutes = null, photoPath = null, mainProtein = null, leftoversKeepDays = null, freezesWell = false,
            seasoning = Seasoning.NONE, marinateMinHours = null, marinateMaxHours = null,
            source = RecipeSource.MANUAL, sourceUrl = null, createdAt = t1, updatedAt = t1,
        ),
    )
    private val recipeIngredients = listOf(
        RecipeIngredientEntity(1, 100, 0, "500 g chicken thighs, diced", 10, 500.0, "g", "diced", false),
        RecipeIngredientEntity(2, 100, 1, "salt to taste", 11, null, null, null, true),
    )
    private val steps = listOf(RecipeStepEntity(1, 100, 0, "Brown the chicken.\nThen simmer."))
    private val cuisines = listOf(CuisineEntity(1, "Indian", true), CuisineEntity(2, "Home", false))
    private val recipeCuisines = listOf(RecipeCuisineEntity(100, 1))
    private val tags = listOf(TagEntity(1, "Weeknight"))
    private val recipeTags = listOf(RecipeTagEntity(100, 1))
    private val recipeSuits = listOf(RecipeSuitsEntity(101, Protein.CHICKEN))
    private val meals = listOf(
        MealEntity(200, MealStatus.COOKED, 4, 2, t2, true, t1),
        MealEntity(201, MealStatus.PLANNED, 2, null, null, false, t1),
    )
    private val mealDishes = listOf(
        MealDishEntity(1, 200, 100, "Chicken curry", DishRole.MAIN, Rating.UP, t2),
        MealDishEntity(2, 201, null, "Deleted soup", DishRole.SIDE, null, null),
    )
    private val cookNotes = listOf(CookNoteEntity(1, 100, 200, "Less salt", t1, t2))
    private val inventoryItems = listOf(
        InventoryItemEntity(1, InventoryKind.LEFTOVER, null, 200, null, "Chicken curry", Location.FRIDGE, 2.0, null, day, true, t1, t2, t2),
        InventoryItemEntity(2, InventoryKind.INGREDIENT, 11, null, null, null, Location.PANTRY, null, Level.LOW, null, false, t1, null, null),
    )
    private val inventoryEvents = listOf(
        InventoryEventEntity(
            id = 1, occurredAt = t2, type = EventType.DISCARD, inventoryItemId = 1, ingredientId = 10, mealId = 200,
            amountDelta = -1.5, levelAfter = Level.OUT, locationFrom = Location.FRIDGE, locationTo = Location.FREEZER,
            discardReason = DiscardReason.SPOILED, wasUseSoon = true,
            itemSnapshot = InventoryItem(
                id = 1, kind = InventoryKind.INGREDIENT, ingredientId = 10, location = Location.FRIDGE, amount = 3.5,
                useBy = day, addedAt = t1, openedAt = t2,
            ),
            actionId = "action-1",
        ),
    )
    private val manualItems = listOf(
        GroceryManualItemEntity(1, 10, null, 2.0, "kg", "free range", 100, t1),
        GroceryManualItemEntity(2, null, "Paper towels", null, null, null, null, t2),
    )
    private val cartEntries = listOf(GroceryCartEntryEntity(1, 10, null, 1.25, "kg", t1), GroceryCartEntryEntity(2, null, 2, null, null, t2))
    private val dismissals = listOf(GroceryDismissalEntity(11, null, Level.LOW, t2))
    private val buyOriginals = listOf(GroceryBuyOriginalEntity(200, 10))
    private val planSlots = listOf(
        PlanSlotEntity(day, MealType.DINNER, SlotKind.COOK, 201, 3, t2),
        PlanSlotEntity(day.plusDays(1), MealType.LUNCH, SlotKind.LEFTOVERS, null, null, null),
    )
    private val slotPortions = listOf(PlanSlotPortionsEntity(day.plusDays(2), MealType.DINNER, 5))
    private val mealSubstitutions = listOf(MealSubstitutionEntity(200, 2, null), MealSubstitutionEntity(201, 1, 1))

    private suspend fun seedKitchen() {
        db.categoryDao().insertAll(categories)
        db.ingredientDao().insertAll(ingredients)
        db.ingredientAliasDao().insertAll(aliases)
        db.ingredientUnitDao().insertAll(units)
        db.ingredientNutritionDao().upsertAll(nutrition)
        substitutions.forEach { db.substitutionDao().insert(it) }
        db.substitutionDao().insertParts(substitutionParts)
        recipes.forEach { db.recipeDao().insert(it) }
        db.recipeDao().insertIngredients(recipeIngredients)
        db.recipeDao().insertSteps(steps)
        db.recipeDao().insertSuits(recipeSuits)
        db.cuisineDao().insertAll(cuisines)
        db.cuisineDao().insertRecipeLinks(recipeCuisines)
        tags.forEach { db.tagDao().insert(it) }
        db.tagDao().insertRecipeLinks(recipeTags)
        meals.forEach { db.cookDao().insertMeal(it) }
        db.cookDao().insertDishes(mealDishes)
        cookNotes.forEach { db.cookNoteDao().insert(it) }
        inventoryItems.forEach { db.inventoryItemDao().insert(it) }
        db.inventoryEventDao().insertAll(inventoryEvents)
        manualItems.forEach { db.groceryDao().insertManualItem(it) }
        cartEntries.forEach { db.groceryDao().insertCartEntry(it) }
        dismissals.forEach { db.groceryDao().upsertDismissal(it) }
        buyOriginals.forEach { db.groceryDao().insertBuyOriginal(it) }
        db.planDao().insertSlotRows(planSlots)
        slotPortions.forEach { db.planDao().upsertSlotPortions(it) }
        db.mealSubstitutionDao().insertAll(mealSubstitutions)
        photosDir.mkdirs()
        curryPhoto.writeBytes(curryPhotoBytes)
    }

    private fun expectedTables() = ExportTables(
        category = categories.map { it.toRow() },
        ingredient = ingredients.map { it.toRow() },
        ingredientAlias = aliases.map { it.toRow() },
        ingredientUnit = units.map { it.toRow() },
        ingredientNutrition = nutrition.map { it.toRow() },
        substitution = substitutions.map { it.toRow() },
        substitutionPart = substitutionParts.map { it.toRow() },
        recipe = recipes.map { it.toRow() },
        recipeIngredient = recipeIngredients.map { it.toRow() },
        recipeStep = steps.map { it.toRow() },
        cuisine = cuisines.map { it.toRow() },
        recipeCuisine = recipeCuisines.map { it.toRow() },
        tag = tags.map { it.toRow() },
        recipeTag = recipeTags.map { it.toRow() },
        recipeSuits = recipeSuits.map { it.toRow() },
        cookNote = cookNotes.map { it.toRow() },
        inventoryItem = inventoryItems.map { it.toRow() },
        inventoryEvent = inventoryEvents.map { it.toRow() },
        groceryManualItem = manualItems.map { it.toRow() },
        groceryCartEntry = cartEntries.map { it.toRow() },
        groceryDismissal = dismissals.map { it.toRow() },
        groceryBuyOriginal = buyOriginals.map { it.toRow() },
        meal = meals.map { it.toRow() },
        mealDish = mealDishes.map { it.toRow() },
        planSlot = planSlots.map { it.toRow() },
        planSlotPortions = slotPortions.map { it.toRow() },
        mealSubstitution = mealSubstitutions.map { it.toRow() },
    )

    private fun TestScope.settingsStore(): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        scope = backgroundScope,
        produceFile = { File(tmp.root, "settings.preferences_pb") },
    )

    private fun TestScope.exporter(settings: DataStore<Preferences> = settingsStore()) =
        RoomExporter(context, db, settings, clock, dispatcher)

    private fun target(): File = File(tmp.root, "sous-export.zip")

    private fun stagedFiles(): List<String> =
        context.cacheDir.listFiles().orEmpty().map { it.name }.filter { it.startsWith(RoomExporter.STAGING_PREFIX) }

    private fun ZipFile.text(entry: String): String = getInputStream(getEntry(entry)).use { it.readBytes().decodeToString() }

    @Before fun setUp() {
        photosDir.deleteRecursively()
    }

    @After fun tearDown() {
        db.close()
        photosDir.deleteRecursively()
    }

    @Test
    fun `a seeded kitchen exports every table, the settings, photos and Markdown`() = runTest(dispatcher) {
        seedKitchen()
        val settings = settingsStore()
        settings.edit {
            it[intPreferencesKey("dinner_portions")] = 4
            it[stringSetPreferencesKey("weekend_days")] = setOf("SUNDAY", "SATURDAY")
        }
        val file = target()

        val result = exporter(settings).export(Uri.fromFile(file))

        assertEquals(ExportResult.Success(recipes = 2, photos = 1, bytes = file.length(), skippedPhotos = 0), result)
        ZipFile(file).use { zip ->
            assertEquals(
                setOf("data.json", "photos/3f2a.jpg", "recipes/chicken-curry.md", "recipes/dry-rub.md"),
                zip.entries().asSequence().map { it.name }.toSet(),
            )
            val document = ExportFormat.decode(zip.text(ExportFormat.DATA_JSON))
            assertEquals(
                ExportDocument(
                    appVersion = BuildConfig.VERSION_NAME,
                    databaseVersion = SousDatabase.VERSION,
                    exportedAt = exportedAt,
                    tables = expectedTables(),
                    settings = mapOf(
                        "dinner_portions" to ExportSetting.IntValue(4),
                        "weekend_days" to ExportSetting.StringSetValue(listOf("SATURDAY", "SUNDAY")),
                    ),
                ),
                document,
            )
            assertEquals(1, document.formatVersion)
            assertEquals("photos/3f2a.jpg", document.tables.recipe[0].photoPath)
            assertArrayEquals(curryPhotoBytes, zip.getInputStream(zip.getEntry("photos/3f2a.jpg")).use { it.readBytes() })

            val curry = zip.text("recipes/chicken-curry.md")
            assertTrue(curry, curry.startsWith("# Chicken curry\n\n![Chicken curry](../photos/3f2a.jpg)\n"))
            assertTrue(curry, "- **Cuisines:** Indian" in curry)
            assertTrue(curry, "- **Tags:** Weeknight" in curry)
            assertTrue(curry, "- 500 g chicken thighs, diced" in curry)
            assertTrue(curry, "1. Brown the chicken." in curry)
            assertTrue(curry, "- **2026-11-30:** Less salt" in curry)
            assertTrue(zip.text("recipes/dry-rub.md").startsWith("# Dry rub\n"))
        }
        assertEquals(emptyList<String>(), stagedFiles())
    }

    @Test
    fun `only photos a recipe points at are exported`() = runTest(dispatcher) {
        seedKitchen()
        File(photosDir, "left-behind.jpg").writeBytes(byteArrayOf(1, 2))
        val file = target()

        exporter().export(Uri.fromFile(file))

        ZipFile(file).use { zip ->
            assertEquals(
                listOf("photos/3f2a.jpg"),
                zip.entries().asSequence().map { it.name }.filter { it.startsWith("photos/") }.toList(),
            )
        }
    }

    @Test
    fun `an unreadable photo is skipped and counted, and its recipe exports without one`() = runTest(dispatcher) {
        seedKitchen()
        val missing = File(photosDir, "gone.jpg")
        db.recipeDao().update(recipes[1].copy(photoPath = missing.path))
        val file = target()

        val result = exporter().export(Uri.fromFile(file))

        assertEquals(ExportResult.Success(recipes = 2, photos = 1, bytes = file.length(), skippedPhotos = 1), result)
        ZipFile(file).use { zip ->
            assertNull(zip.getEntry("photos/gone.jpg"))
            assertTrue(zip.getEntry("photos/3f2a.jpg") != null)
            val rows = ExportFormat.decode(zip.text(ExportFormat.DATA_JSON)).tables.recipe
            assertEquals(listOf("photos/3f2a.jpg", null), rows.map { it.photoPath })
            assertFalse("../photos/" in zip.text("recipes/dry-rub.md"))
        }
    }

    @Test
    fun `exporting changes no data`() = runTest(dispatcher) {
        seedKitchen()
        val before = snapshotOfDatabase()
        val photosBefore = photosDir.listFiles().orEmpty().associate { it.name to it.readBytes().toList() }

        exporter().export(Uri.fromFile(target()))

        assertEquals(before, snapshotOfDatabase())
        assertEquals(photosBefore, photosDir.listFiles().orEmpty().associate { it.name to it.readBytes().toList() })
    }

    @Test
    fun `an empty database exports empty tables`() = runTest(dispatcher) {
        val file = target()

        val result = exporter().export(Uri.fromFile(file))

        assertEquals(ExportResult.Success(recipes = 0, photos = 0, bytes = file.length(), skippedPhotos = 0), result)
        ZipFile(file).use { zip ->
            assertEquals(listOf("data.json"), zip.entries().asSequence().map { it.name }.toList())
            val document = ExportFormat.decode(zip.text(ExportFormat.DATA_JSON))
            assertTrue(document.tables.recipe.isEmpty())
            assertTrue(document.tables.category.isEmpty())
            assertEquals(emptyMap<String, ExportSetting>(), document.settings)
        }
    }

    @Test
    fun `a target that can't be opened fails and leaves no staged file`() = runTest(dispatcher) {
        seedKitchen()
        val unreachable = File(tmp.root, "no/such/dir/sous-export.zip")

        val result = exporter().export(Uri.fromFile(unreachable))

        assertEquals(ExportResult.Failed(ExportResult.Reason.CantOpenTarget), result)
        assertFalse(unreachable.exists())
        assertEquals(emptyList<String>(), stagedFiles())
    }

    /** Every table's rows, as the exporter reads them. */
    private suspend fun snapshotOfDatabase(): List<List<Any>> {
        val dao = db.backupDao()
        return listOf(
            dao.category(), dao.ingredient(), dao.ingredientAlias(), dao.ingredientUnit(), dao.ingredientNutrition(),
            dao.substitution(), dao.substitutionPart(), dao.recipe(), dao.recipeIngredient(), dao.recipeStep(),
            dao.cuisine(), dao.recipeCuisine(), dao.tag(), dao.recipeTag(), dao.recipeSuits(), dao.cookNote(),
            dao.inventoryItem(), dao.inventoryEvent(), dao.groceryManualItem(), dao.groceryCartEntry(),
            dao.groceryDismissal(), dao.groceryBuyOriginal(), dao.meal(), dao.mealDish(), dao.planSlot(),
            dao.planSlotPortions(), dao.mealSubstitution(),
        )
    }
}

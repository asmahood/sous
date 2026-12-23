package com.asmahood.sous.data.backup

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
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.LibraryStatus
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
import java.io.File
import java.time.Instant
import java.time.LocalDate

/**
 * A kitchen with at least one row in every table (each list in primary key order) and one recipe
 * photo in [photosDir], shared by the export and import tests.
 */
class BackupKitchen(private val photosDir: File) {
    val t1 = Instant.parse("2026-11-30T17:05:00.123Z")
    val t2 = Instant.parse("2026-12-01T08:00:00Z")
    val day = LocalDate.of(2026, 12, 2)

    val curryPhoto = File(photosDir, "3f2a.jpg")
    val curryPhotoBytes = byteArrayOf(-1, -40, -1, 1, 2, 3, 4)

    val categories = listOf(
        CategoryEntity(1, "Produce", 0, TrackingMode.EXACT, BaseUnit.GRAM, Location.FRIDGE, 3, 7, 90),
        CategoryEntity(2, "Spices", 1, TrackingMode.LEVEL, BaseUnit.EACH, Location.PANTRY, null, null, null),
    )
    val ingredients = listOf(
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
    val aliases = listOf(IngredientAliasEntity(1, 10, "chicken thigh", true), IngredientAliasEntity(2, 11, "sel", false))
    val units = listOf(IngredientUnitEntity(1, 10, "thigh", 120.25, true))
    val nutrition = listOf(
        IngredientNutritionEntity(
            10, 1234, "Chicken, thigh", 100.0, 177.0, 9.0, 2.5, 90.0, 80.0, 0.0, 0.0, 0.0, 22.0, 250.0, 10.0, 1.1,
            NutritionSource.SEED,
        ),
    )
    val substitutions = listOf(
        SubstitutionEntity(1, 10, 1.0, "cup", true, "Works in curries", SubstitutionSource.SEED, "sub_1", false),
        // An AI suggestion used once (#50 AC3).
        SubstitutionEntity(2, 10, 1.0, "cup", false, "less tangy", SubstitutionSource.AI, null, false, oneOff = true),
    )
    val substitutionParts = listOf(SubstitutionPartEntity(1, 1, 11, 0.75, "tsp"), SubstitutionPartEntity(2, 2, 11, 1.0, "cup"))
    val recipes = listOf(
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
        // A glazed side, its glaze and a dressing (#364).
        plainRecipe(102, "Roast carrots", RecipeType.SIDE, Seasoning.GLAZED),
        plainRecipe(103, "Honey glaze", RecipeType.GLAZE),
        plainRecipe(104, "Lemon vinaigrette", RecipeType.DRESSING),
    )

    private fun plainRecipe(id: Long, name: String, type: RecipeType, seasoning: Seasoning = Seasoning.NONE) = RecipeEntity(
        id = id, name = name, type = type, servings = 4, prepMinutes = null, cookMinutes = null, photoPath = null,
        mainProtein = null, leftoversKeepDays = null, freezesWell = false, seasoning = seasoning, marinateMinHours = null,
        marinateMaxHours = null, source = RecipeSource.MANUAL, sourceUrl = null, createdAt = t1, updatedAt = t1,
    )
    val recipeIngredients = listOf(
        RecipeIngredientEntity(1, 100, 0, "500 g chicken thighs, diced", 10, 500.0, "g", "diced", false),
        RecipeIngredientEntity(2, 100, 1, "salt to taste", 11, null, null, null, true),
    )
    val steps = listOf(RecipeStepEntity(1, 100, 0, "Brown the chicken.\nThen simmer."))
    val cuisines = listOf(CuisineEntity(1, "Indian", true), CuisineEntity(2, "Home", false))
    val recipeCuisines = listOf(RecipeCuisineEntity(100, 1))
    val tags = listOf(TagEntity(1, "Weeknight"))
    val recipeTags = listOf(RecipeTagEntity(100, 1))
    val recipeSuits = listOf(RecipeSuitsEntity(101, Protein.CHICKEN))
    val meals = listOf(
        MealEntity(200, MealStatus.COOKED, 4, 2, t2, true, t1),
        MealEntity(201, MealStatus.PLANNED, 2, null, null, false, t1),
    )
    val mealDishes = listOf(
        MealDishEntity(1, 200, 100, "Chicken curry", DishRole.MAIN, Rating.UP, t2),
        MealDishEntity(2, 201, null, "Deleted soup", DishRole.SIDE, null, null),
        MealDishEntity(3, 200, 102, "Roast carrots", DishRole.SIDE, null, null),
        MealDishEntity(4, 200, 103, "Honey glaze", DishRole.SEASONING, Rating.MEH, t2, forDishId = 3),
    )
    val cookNotes = listOf(CookNoteEntity(1, 100, 200, "Less salt", t1, t2))
    val inventoryItems = listOf(
        InventoryItemEntity(1, InventoryKind.LEFTOVER, null, 200, null, "Chicken curry", Location.FRIDGE, 2.0, null, day, true, t1, t2, t2),
        InventoryItemEntity(2, InventoryKind.INGREDIENT, 11, null, null, null, Location.PANTRY, null, Level.LOW, null, false, t1, null, null),
    )
    val inventoryEvents = listOf(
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
    val manualItems = listOf(
        GroceryManualItemEntity(1, 10, null, 2.0, "kg", "free range", 100, t1),
        GroceryManualItemEntity(2, null, "Paper towels", null, null, null, null, t2),
    )
    val cartEntries = listOf(GroceryCartEntryEntity(1, 10, null, 1.25, "kg", t1), GroceryCartEntryEntity(2, null, 2, null, null, t2))
    val dismissals = listOf(GroceryDismissalEntity(11, null, Level.LOW, t2))
    val buyOriginals = listOf(GroceryBuyOriginalEntity(200, 10))
    val planSlots = listOf(
        PlanSlotEntity(day, MealType.DINNER, SlotKind.COOK, 201, 3, t2),
        PlanSlotEntity(day.plusDays(1), MealType.LUNCH, SlotKind.LEFTOVERS, null, null, null),
    )
    val slotPortions = listOf(PlanSlotPortionsEntity(day.plusDays(2), MealType.DINNER, 5))
    val mealSubstitutions = listOf(MealSubstitutionEntity(200, 2, null), MealSubstitutionEntity(201, 1, 1))

    /** A snack and a dessert, the snack made off-plan, and its servings in the fridge (#368). */
    val snackRecipes = listOf(plainRecipe(105, "Protein balls", RecipeType.SNACK), plainRecipe(106, "Brownies", RecipeType.DESSERT))
    val snackMeal = MealEntity(202, MealStatus.COOKED, 6, 5, t2, false, t2)
    val snackDishes = listOf(MealDishEntity(5, 202, 105, "Protein balls", DishRole.SNACK, Rating.UP, t2))
    val snackServings =
        InventoryItemEntity(3, InventoryKind.PREPARED, null, null, 105, "Protein balls", Location.FRIDGE, 5.0, null, day, false, t2, null, null)

    /**
     * A sauce, sauced wings that come with it, a side that comes with the glaze, and an AI rub
     * still a trial and one discarded (#387). The comes-with recipes are inserted first.
     */
    val sauceRecipes = listOf(
        plainRecipe(107, "Honey garlic sauce", RecipeType.SAUCE),
        plainRecipe(108, "Chicken wings", RecipeType.MAIN, Seasoning.SAUCED).copy(defaultSeasoningId = 107),
        plainRecipe(109, "AI rub", RecipeType.SPICE_RUB).copy(libraryStatus = LibraryStatus.TRIAL, source = RecipeSource.AI),
        plainRecipe(110, "Old AI rub", RecipeType.SPICE_RUB).copy(libraryStatus = LibraryStatus.DISCARDED, source = RecipeSource.AI),
    )

    suspend fun seedSauces(db: SousDatabase) {
        sauceRecipes.forEach { db.recipeDao().insert(it) }
        val carrots = db.recipeDao().getById(102)!!
        db.recipeDao().update(carrots.copy(defaultSeasoningId = 103))
    }

    suspend fun seedSnacks(db: SousDatabase) {
        snackRecipes.forEach { db.recipeDao().insert(it) }
        db.cookDao().insertMeal(snackMeal)
        db.cookDao().insertDishes(snackDishes)
        db.inventoryItemDao().insert(snackServings)
    }

    suspend fun seed(db: SousDatabase) {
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

    fun tables() = ExportTables(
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

    /** Every table's rows, as the exporter reads them. */
    suspend fun snapshot(db: SousDatabase): List<List<Any>> {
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

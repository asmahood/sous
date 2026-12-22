package com.asmahood.sous.data.backup

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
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
import com.asmahood.sous.testing.SousJUnitRunner
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class ExportFormatTest {

    private val t1 = Instant.parse("2026-11-30T17:05:00.123Z")
    private val t2 = Instant.parse("2026-12-01T08:00:00Z")
    private val day = LocalDate.of(2026, 12, 2)
    private val photosDir = File("/data/user/0/com.asmahood.sous/files/photos")

    // One entity per table with every column set, and one with every nullable column null.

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
    private val units = listOf(IngredientUnitEntity(1, 10, "thigh", 120.25, true), IngredientUnitEntity(2, 11, "pinch", 0.4, false))
    private val nutrition = listOf(
        IngredientNutritionEntity(
            10, 1234, "Chicken, thigh", 100.0, 177.0, 9.0, 2.5, 90.0, 80.0, 0.0, 0.0, 0.0, 22.0, 250.0, 10.0, 1.1,
            NutritionSource.SEED,
        ),
        IngredientNutritionEntity(
            11, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            NutritionSource.USER,
        ),
    )
    private val substitutions = listOf(
        SubstitutionEntity(1, 10, 1.0, "cup", true, "Works in curries", SubstitutionSource.SEED, "sub_1", false),
        SubstitutionEntity(2, 11, 2.5, "g", false, null, SubstitutionSource.USER, null, true),
        SubstitutionEntity(3, 10, 1.0, "cup", false, "less tangy", SubstitutionSource.AI, null, false, oneOff = true),
    )
    private val substitutionParts = listOf(SubstitutionPartEntity(1, 1, 11, 0.75, "tsp"))
    private val recipes = listOf(
        RecipeEntity(
            id = 100, name = "Chicken curry", type = RecipeType.MAIN, servings = 4, prepMinutes = 15, cookMinutes = 70,
            photoPath = "${photosDir.path}/3f2a.jpg", mainProtein = Protein.CHICKEN, leftoversKeepDays = 3,
            freezesWell = true, seasoning = Seasoning.MARINATED, marinateMinHours = 2.0, marinateMaxHours = 12.5,
            source = RecipeSource.URL, sourceUrl = "https://example.com/curry", createdAt = t1, updatedAt = t2,
        ),
        RecipeEntity(
            id = 101, name = "Dry rub", type = RecipeType.SPICE_RUB, servings = 1, prepMinutes = null,
            cookMinutes = null, photoPath = null, mainProtein = null, leftoversKeepDays = null, freezesWell = false,
            seasoning = Seasoning.NONE, marinateMinHours = null, marinateMaxHours = null,
            source = RecipeSource.MANUAL, sourceUrl = null, createdAt = t1, updatedAt = t1,
        ),
        sideRecipe(102, "Roast carrots", RecipeType.SIDE, Seasoning.GLAZED),
        sideRecipe(103, "Honey glaze", RecipeType.GLAZE),
        sideRecipe(104, "Lemon vinaigrette", RecipeType.DRESSING),
        sideRecipe(105, "Green salad", RecipeType.SIDE, Seasoning.DRESSED),
        sideRecipe(106, "Roast potatoes", RecipeType.SIDE, Seasoning.SEASONED),
    )

    private fun sideRecipe(id: Long, name: String, type: RecipeType, seasoning: Seasoning = Seasoning.NONE) = RecipeEntity(
        id = id, name = name, type = type, servings = 4, prepMinutes = null, cookMinutes = null, photoPath = null,
        mainProtein = null, leftoversKeepDays = null, freezesWell = false, seasoning = seasoning, marinateMinHours = null,
        marinateMaxHours = null, source = RecipeSource.MANUAL, sourceUrl = null, createdAt = t1, updatedAt = t1,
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
    private val cookNotes = listOf(CookNoteEntity(1, 100, 200, "Less salt", t1, t2), CookNoteEntity(2, 100, null, "Good", t1, t1))
    private val inventoryItems = listOf(
        InventoryItemEntity(
            1, InventoryKind.LEFTOVER, null, 200, null, "Chicken curry", Location.FRIDGE, 2.0, null, day, true, t1,
            t2, t2,
        ),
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
        InventoryEventEntity(
            id = 2, occurredAt = t1, type = EventType.ADD, inventoryItemId = null, ingredientId = null, mealId = null,
            amountDelta = null, levelAfter = null, locationFrom = null, locationTo = null, discardReason = null,
            wasUseSoon = false, itemSnapshot = null, actionId = "action-2",
        ),
    )
    private val manualItems = listOf(
        GroceryManualItemEntity(1, 10, null, 2.0, "kg", "free range", 100, t1),
        GroceryManualItemEntity(2, null, "Paper towels", null, null, null, null, t2),
    )
    private val cartEntries = listOf(
        GroceryCartEntryEntity(1, 10, null, 1.25, "kg", t1),
        GroceryCartEntryEntity(2, null, 2, null, null, t2),
    )
    private val dismissals = listOf(
        GroceryDismissalEntity(10, 300.0, null, t1),
        GroceryDismissalEntity(11, null, Level.LOW, t2),
    )
    private val buyOriginals = listOf(GroceryBuyOriginalEntity(200, 10))
    private val meals = listOf(
        MealEntity(200, MealStatus.COOKED, 4, 2, t2, true, t1),
        MealEntity(201, MealStatus.PLANNED, 2, null, null, false, t1),
    )
    private val mealDishes = listOf(
        MealDishEntity(1, 200, 100, "Chicken curry", DishRole.MAIN, Rating.UP, t2),
        MealDishEntity(2, 201, null, "Deleted soup", DishRole.SIDE, null, null),
        MealDishEntity(3, 200, 102, "Roast carrots", DishRole.SIDE, null, null),
        MealDishEntity(4, 200, 103, "Honey glaze", DishRole.SEASONING, Rating.MEH, t2, forDishId = 3),
    )
    private val planSlots = listOf(
        PlanSlotEntity(day, MealType.DINNER, SlotKind.COOK, 201, 3, t2),
        PlanSlotEntity(day.plusDays(1), MealType.LUNCH, SlotKind.LEFTOVERS, null, null, null),
    )
    private val slotPortions = listOf(PlanSlotPortionsEntity(day.plusDays(2), MealType.DINNER, 5))
    private val mealSubstitutions = listOf(MealSubstitutionEntity(201, 1, 1), MealSubstitutionEntity(200, 2, null))

    private fun tables() = ExportTables(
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

    private val settings = mapOf(
        "dinner_portions" to ExportSetting.IntValue(4),
        "digest_enabled" to ExportSetting.BooleanValue(false),
        "weekly_nudge_day" to ExportSetting.StringValue("SUNDAY"),
        "weekend_days" to ExportSetting.StringSetValue(listOf("SATURDAY", "SUNDAY")),
    )

    private fun document() = ExportDocument(
        appVersion = "1.4.0",
        databaseVersion = 4,
        exportedAt = t2,
        tables = tables(),
        settings = settings,
    )

    @Test
    fun `every table round-trips through the JSON back to the same entities`() {
        val back = ExportFormat.decode(ExportFormat.encode(document())).tables

        assertEquals(categories, back.category.map { it.toEntity() })
        assertEquals(ingredients, back.ingredient.map { it.toEntity() })
        assertEquals(aliases, back.ingredientAlias.map { it.toEntity() })
        assertEquals(units, back.ingredientUnit.map { it.toEntity() })
        assertEquals(nutrition, back.ingredientNutrition.map { it.toEntity() })
        assertEquals(substitutions, back.substitution.map { it.toEntity() })
        assertEquals(substitutionParts, back.substitutionPart.map { it.toEntity() })
        assertEquals(recipes, back.recipe.map { it.toEntity(photosDir) })
        assertEquals(recipeIngredients, back.recipeIngredient.map { it.toEntity() })
        assertEquals(steps, back.recipeStep.map { it.toEntity() })
        assertEquals(cuisines, back.cuisine.map { it.toEntity() })
        assertEquals(recipeCuisines, back.recipeCuisine.map { it.toEntity() })
        assertEquals(tags, back.tag.map { it.toEntity() })
        assertEquals(recipeTags, back.recipeTag.map { it.toEntity() })
        assertEquals(recipeSuits, back.recipeSuits.map { it.toEntity() })
        assertEquals(cookNotes, back.cookNote.map { it.toEntity() })
        assertEquals(inventoryItems, back.inventoryItem.map { it.toEntity() })
        assertEquals(inventoryEvents, back.inventoryEvent.map { it.toEntity() })
        assertEquals(manualItems, back.groceryManualItem.map { it.toEntity() })
        assertEquals(cartEntries, back.groceryCartEntry.map { it.toEntity() })
        assertEquals(dismissals, back.groceryDismissal.map { it.toEntity() })
        assertEquals(buyOriginals, back.groceryBuyOriginal.map { it.toEntity() })
        assertEquals(meals, back.meal.map { it.toEntity() })
        assertEquals(mealDishes, back.mealDish.map { it.toEntity() })
        assertEquals(planSlots, back.planSlot.map { it.toEntity() })
        assertEquals(slotPortions, back.planSlotPortions.map { it.toEntity() })
        assertEquals(mealSubstitutions, back.mealSubstitution.map { it.toEntity() })
    }

    @Test
    fun `an always-on-hand ingredient round-trips by its tracking mode's name`() {
        val water = ingredients[1].copy(id = 12, name = "Water", trackingMode = TrackingMode.ALWAYS_ON_HAND, seedKey = "water")
        val row = water.toRow()

        assertEquals("ALWAYS_ON_HAND", row.trackingMode)
        assertEquals(water, row.toEntity())
    }

    @Test
    fun `the whole document round-trips`() {
        val document = document()

        assertEquals(document, ExportFormat.decode(ExportFormat.encode(document)))
    }

    @Test
    fun `the file covers every table and column of the newest schema except ingredient_fts`() {
        val schemaDir = File("schemas/com.asmahood.sous.data.db.SousDatabase")
        val newest = schemaDir.listFiles { f -> f.extension == "json" }!!.maxBy { it.nameWithoutExtension.toInt() }
        val schema = Json.parseToJsonElement(newest.readText()).jsonObject["database"]!!.jsonObject
        val expected = schema["entities"]!!.jsonArray
            .map { it.jsonObject }
            .filter { it["tableName"]!!.jsonPrimitive.content != "ingredient_fts" }
            .associate { entity ->
                entity["tableName"]!!.jsonPrimitive.content to
                    entity["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }.toSet()
            }

        val descriptor = ExportTables.serializer().descriptor
        val actual = (0 until descriptor.elementsCount).associate { i ->
            val row = descriptor.getElementDescriptor(i).getElementDescriptor(0)
            descriptor.getElementName(i) to row.elementNames.toSet()
        }

        assertEquals(expected, actual)
    }

    @Test
    fun `rows are keyed by column name with ISO dates and enum names`() {
        val json = Json.parseToJsonElement(ExportFormat.encode(document())).jsonObject
        val tables = json["tables"]!!.jsonObject
        val recipe = tables["recipe"]!!.jsonArray[0].jsonObject
        val bare = tables["recipe"]!!.jsonArray[1].jsonObject
        val slot = tables["plan_slot"]!!.jsonArray[0].jsonObject
        val event = tables["inventory_event"]!!.jsonArray[0].jsonObject

        assertEquals(JsonPrimitive(100L), recipe["id"])
        assertEquals(JsonPrimitive("SPICE_RUB"), bare["type"])
        assertEquals(JsonPrimitive("2026-11-30T17:05:00.123Z"), recipe["created_at"])
        assertEquals(JsonPrimitive("2026-12-02"), slot["date"])
        // Nulls are written, so every row has every column.
        assertEquals(JsonNull, bare["source_url"])
        assertEquals(recipe.keys, bare.keys)
        // The snapshot is an object, not a string.
        assertTrue(event["item_snapshot"] is JsonObject)
        assertEquals(JsonPrimitive(10L), event["item_snapshot"]!!.jsonObject["ingredientId"])
    }

    @Test
    fun `the header comes first and the file is pretty-printed`() {
        val text = ExportFormat.encode(document())
        val json = Json.parseToJsonElement(text).jsonObject

        assertEquals(listOf("formatVersion", "appVersion", "databaseVersion", "exportedAt", "tables", "settings"), json.keys.toList())
        assertEquals(1, json["formatVersion"]!!.jsonPrimitive.int)
        assertEquals("1.4.0", json["appVersion"]!!.jsonPrimitive.content)
        assertEquals(4, json["databaseVersion"]!!.jsonPrimitive.int)
        assertEquals("2026-12-01T08:00:00Z", json["exportedAt"]!!.jsonPrimitive.content)
        assertTrue(text.startsWith("{\n    \"formatVersion\": 1,\n"))
        assertEquals(ExportHeader(1, "1.4.0", 4, t2), document().header)
    }

    @Test
    fun `a photo path becomes its zip entry and goes back under the given photos dir`() {
        val row = recipes[0].toRow()
        val otherDir = File("/data/user/0/com.asmahood.sous.debug/files/photos")

        assertEquals("photos/3f2a.jpg", row.photoPath)
        assertEquals("${otherDir.path}/3f2a.jpg", row.toEntity(otherDir).photoPath)
        assertEquals(null, recipes[1].toRow().photoPath)
    }

    @Test
    fun `a photo entry outside the photos folder is rejected`() {
        assertEquals("a.jpg", ExportFormat.photoFileName("photos/a.jpg"))
        listOf("a.jpg", "photos/", "photos/..", "photos/.", "photos/x/a.jpg", "photos/..\\a.jpg", "recipes/a.md")
            .forEach { entry ->
                assertThrows(entry, IllegalArgumentException::class.java) { ExportFormat.photoFileName(entry) }
            }
    }

    @Test
    fun `zip entry names`() {
        assertEquals("recipes/chicken-curry.md", ExportFormat.recipeEntry("chicken-curry"))
        assertEquals("photos/x.jpg", ExportFormat.photoEntry("/any/where/x.jpg"))
        assertEquals("data.json", ExportFormat.DATA_JSON)
    }

    @Test
    fun `every preference type round-trips through the JSON`() {
        val bytes = byteArrayOf(0, 1, 127, -128)
        val prefs = mutablePreferencesOf(
            intPreferencesKey("i") to 4,
            longPreferencesKey("l") to 9_000_000_000L,
            booleanPreferencesKey("b") to true,
            floatPreferencesKey("f") to 1.5f,
            doublePreferencesKey("d") to 2.25,
            stringPreferencesKey("s") to "1,2,3",
            stringSetPreferencesKey("set") to setOf("SUNDAY", "MONDAY"),
            byteArrayPreferencesKey("bytes") to bytes,
        )

        val exported = prefs.toExportSettings()
        assertEquals(listOf("b", "bytes", "d", "f", "i", "l", "s", "set"), exported.keys.toList())
        assertEquals(ExportSetting.StringSetValue(listOf("MONDAY", "SUNDAY")), exported["set"])

        val decoded = ExportFormat.decode(ExportFormat.encode(document().copy(settings = exported))).settings
        val restored = mutablePreferencesOf()
        decoded.writeTo(restored)

        assertEquals(4, restored[intPreferencesKey("i")])
        assertEquals(9_000_000_000L, restored[longPreferencesKey("l")])
        assertEquals(true, restored[booleanPreferencesKey("b")])
        assertEquals(1.5f, restored[floatPreferencesKey("f")])
        assertEquals(2.25, restored[doublePreferencesKey("d")]!!, 0.0)
        assertEquals("1,2,3", restored[stringPreferencesKey("s")])
        assertEquals(setOf("SUNDAY", "MONDAY"), restored[stringSetPreferencesKey("set")])
        assertArrayEquals(bytes, restored[byteArrayPreferencesKey("bytes")])
        assertEquals(8, restored.asMap().size)
    }

    @Test
    fun `settings are written with their type`() {
        val json = Json.parseToJsonElement(ExportFormat.encode(document())).jsonObject["settings"]!!.jsonObject

        val portions = json["dinner_portions"]!!.jsonObject
        assertEquals("int", portions["type"]!!.jsonPrimitive.content)
        assertEquals(4, portions["value"]!!.jsonPrimitive.int)
        assertFalse(json["digest_enabled"]!!.jsonObject["value"]!!.jsonPrimitive.boolean)
        assertEquals("string_set", json["weekend_days"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `the header of a newer file can be read though the file can't`() {
        val newer = """
            {
              "formatVersion": 2,
              "appVersion": "9.0",
              "databaseVersion": 12,
              "exportedAt": "2030-01-01T00:00:00Z",
              "somethingNew": { "a": 1 }
            }
        """.trimIndent()

        assertEquals(ExportHeader(2, "9.0", 12, Instant.parse("2030-01-01T00:00:00Z")), ExportFormat.readHeader(newer))
        assertThrows(SerializationException::class.java) { ExportFormat.decode(newer) }
    }

    @Test
    fun `an unknown key or a missing table is rejected`() {
        val json = Json.parseToJsonElement(ExportFormat.encode(document())).jsonObject
        val tables = json["tables"]!!.jsonObject

        val extraKey = JsonObject(json + ("extra" to JsonPrimitive(1)))
        val missingTable = JsonObject(json + ("tables" to JsonObject(tables - "meal")))
        val missingColumn = JsonObject(
            json + ("tables" to JsonObject(tables + ("tag" to Json.parseToJsonElement("""[{"id": 1}]""")))),
        )

        listOf(extraKey, missingTable, missingColumn).forEach { bad ->
            assertThrows(SerializationException::class.java) { ExportFormat.decode(bad.toString()) }
        }
    }

    @Test
    fun `a file from before one-off substitutions reads every substitution as not one`() {
        val json = Json.parseToJsonElement(ExportFormat.encode(document())).jsonObject
        val tables = json["tables"]!!.jsonObject
        val withoutOneOff = JsonArray(tables["substitution"]!!.jsonArray.map { JsonObject(it.jsonObject - "one_off") })
        val older = JsonObject(json + ("tables" to JsonObject(tables + ("substitution" to withoutOneOff))))

        val read = ExportFormat.decode(older.toString()).tables.substitution.map { it.toEntity() }

        assertEquals(substitutions.map { it.copy(oneOff = false) }, read)
    }

    @Test
    fun `a file from before side seasonings reads every dish as going with the main, and sides' old choices as the migration does`() {
        val json = Json.parseToJsonElement(ExportFormat.encode(document())).jsonObject
        val tables = json["tables"]!!.jsonObject
        val withoutForDish = JsonArray(tables["meal_dish"]!!.jsonArray.map { JsonObject(it.jsonObject - "for_dish_id") })
        val oldSides = JsonArray(
            tables["recipe"]!!.jsonArray.map { row ->
                val seasoning = when (row.jsonObject["id"]!!.jsonPrimitive.long) {
                    102L -> "MARINATED"
                    106L -> "RUBBED"
                    else -> return@map row
                }
                JsonObject(row.jsonObject + ("seasoning" to JsonPrimitive(seasoning)))
            },
        )
        val older = JsonObject(json + ("tables" to JsonObject(tables + ("meal_dish" to withoutForDish) + ("recipe" to oldSides))))

        val read = ExportFormat.decode(older.toString()).tables

        assertEquals(mealDishes.map { it.copy(forDishId = null) }, read.mealDish.map { it.toEntity() })
        val seasonings = read.recipe.map { it.toEntity(photosDir) }.associate { it.id to it.seasoning }
        assertEquals(Seasoning.NONE, seasonings[102])
        assertEquals(Seasoning.SEASONED, seasonings[106])
        assertEquals(Seasoning.MARINATED, seasonings[100])
    }

    @Test
    fun `an unknown enum name fails when mapped to an entity`() {
        val row = categories[0].toRow().copy(defaultLocation = "ATTIC")

        assertThrows(IllegalArgumentException::class.java) { row.toEntity() }
    }
}

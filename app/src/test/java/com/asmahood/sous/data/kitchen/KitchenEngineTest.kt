package com.asmahood.sous.data.kitchen

import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.snapshot.KitchenSettings
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.NutritionPreferences
import com.asmahood.sous.testing.SousJUnitRunner
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class KitchenEngineTest {

    @Test
    fun `settings map onto the engine's settings`() {
        val settings = Settings(
            dinnerPortions = 3,
            lunchPortions = 2,
            dinnerTime = LocalTime.of(19, 30),
            useSoonWindowDays = 4,
            maxLeftoverDays = 3,
            maxCookMinutesWeeknight = 30,
            maxCookMinutesWeekend = null,
            weekendDays = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY),
            favourNutrients = setOf(Nutrient.FIBRE, Nutrient.IRON),
            goEasyNutrients = setOf(Nutrient.SODIUM),
            proteinThresholdGrams = 25,
        )

        assertEquals(
            KitchenSettings(
                dinnerPortions = 3,
                lunchPortions = 2,
                dinnerTime = LocalTime.of(19, 30),
                useSoonWindowDays = 4,
                maxLeftoverDays = 3,
                maxCookMinutesWeeknight = 30,
                maxCookMinutesWeekend = null,
                weekendDays = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY),
                nutrition = NutritionPreferences(
                    favour = setOf(Nutrient.FIBRE, Nutrient.IRON),
                    goEasy = setOf(Nutrient.SODIUM),
                    proteinThresholdGrams = 25,
                ),
            ),
            settings.toKitchenSettings(),
        )
    }

    @Test
    fun `a stored protein threshold under 1 g maps to 1 g`() {
        assertEquals(1, Settings(proteinThresholdGrams = 0).toKitchenSettings().nutrition.proteinThresholdGrams)
        assertEquals(1, Settings(proteinThresholdGrams = -5).toKitchenSettings().nutrition.proteinThresholdGrams)
    }

    /** A sanity bound, not a benchmark: a large kitchen must compute in well under a couple of seconds. */
    @Test
    fun `a few hundred recipes and years of history compute quickly`() {
        val snapshot = bigKitchen(recipes = 300, linesPerRecipe = 8, ingredients = 200, cookedMeals = 1_000)
        KitchenEngine.run(snapshot) // warm up the JIT

        val start = System.nanoTime()
        val state = KitchenEngine.run(snapshot.copy())
        val millis = (System.nanoTime() - start) / 1_000_000

        assertEquals(300, state.matches.size)
        assertEquals(300, state.suggestions.size)
        assertTrue("took $millis ms", millis < 2_000)
    }

    @Test
    fun `a snack or dessert is matched for one batch at its own servings, and isn't suggested for dinner`() {
        val now = Instant.parse("2026-12-02T12:00:00Z")
        val oats = Ingredient(
            id = 1,
            name = "Oats",
            categoryId = 1,
            trackingMode = TrackingMode.EXACT,
            baseUnit = BaseUnit.GRAM,
            usualLocation = Location.PANTRY,
            shelfLifeSource = ShelfLifeSource.FOODKEEPER,
        )
        fun recipe(id: Long, type: RecipeType, servings: Int) =
            Recipe(id = id, name = "Recipe $id", type = type, servings = servings, source = RecipeSource.MANUAL, createdAt = now, updatedAt = now)
        val recipes = listOf(recipe(1, RecipeType.MAIN, 2), recipe(2, RecipeType.SNACK, 12), recipe(3, RecipeType.DESSERT, 8))
        val snapshot = KitchenSnapshot(
            now = now,
            zone = ZoneOffset.UTC,
            settings = Settings().toKitchenSettings(),
            ingredients = listOf(oats),
            ingredientUnits = emptyList(),
            inventory = listOf(InventoryItem(id = 1, kind = InventoryKind.INGREDIENT, ingredientId = 1, location = Location.PANTRY, amount = 100.0, useBy = null, addedAt = now)),
            recipes = recipes,
            recipeIngredients = recipes.map {
                RecipeIngredient(id = it.id, recipeId = it.id, position = 0, originalText = "oats", ingredientId = 1, amount = 10.0 * it.servings, unit = "g")
            },
            recipeCuisines = emptyList(),
            meals = emptyList(),
            mealDishes = emptyList(),
            planSlots = emptyList(),
        )

        val state = KitchenEngine.run(snapshot)

        assertEquals(state.portions, state.matches.getValue(1).recipe.portions)
        assertEquals(12, state.matches.getValue(2).recipe.portions)
        assertEquals(8, state.matches.getValue(3).recipe.portions)
        assertEquals(1.0, state.matches.getValue(2).recipe.factor, 0.0)
        assertEquals(listOf(1L), state.suggestions.map { it.match.recipe.recipe.id })
    }

    private fun bigKitchen(recipes: Int, linesPerRecipe: Int, ingredients: Int, cookedMeals: Int): KitchenSnapshot {
        val now = Instant.parse("2026-12-02T12:00:00Z")
        val today = LocalDate.of(2026, 12, 2)
        val ingredientList = (1L..ingredients).map { id ->
            Ingredient(
                id = id,
                name = "Ingredient $id",
                categoryId = 1,
                trackingMode = if (id % 10 == 0L) TrackingMode.LEVEL else TrackingMode.EXACT,
                baseUnit = BaseUnit.GRAM,
                usualLocation = Location.FRIDGE,
                shelfLifeSource = ShelfLifeSource.FOODKEEPER,
            )
        }
        val inventory = ingredientList.filter { it.id % 3 != 0L && it.trackingMode == TrackingMode.EXACT }.map {
            InventoryItem(
                id = it.id,
                kind = InventoryKind.INGREDIENT,
                ingredientId = it.id,
                location = if (it.id % 7 == 0L) Location.FREEZER else Location.FRIDGE,
                amount = 400.0,
                useBy = today.plusDays(it.id % 5),
                addedAt = now,
            )
        }
        val recipeList = (1L..recipes).map { id ->
            Recipe(
                id = id,
                name = "Recipe $id",
                type = if (id % 4 == 0L) RecipeType.SIDE else RecipeType.MAIN,
                servings = 2,
                source = RecipeSource.MANUAL,
                createdAt = now,
                updatedAt = now,
            )
        }
        var lineId = 0L
        val lines = recipeList.flatMap { recipe ->
            (0 until linesPerRecipe).map { position ->
                RecipeIngredient(
                    id = ++lineId,
                    recipeId = recipe.id,
                    position = position,
                    originalText = "line",
                    ingredientId = (recipe.id * 7 + position * 13) % ingredients + 1,
                    amount = 100.0 + position,
                    unit = "g",
                )
            }
        }
        val meals = (1L..cookedMeals).map { id ->
            Meal(id = id, status = MealStatus.COOKED, portions = 2, createdAt = now)
        }
        val dishes = meals.map {
            MealDish(id = it.id, mealId = it.id, recipeId = it.id % recipes + 1, recipeName = "Recipe", role = DishRole.MAIN)
        }
        val slots = meals.map {
            PlanSlot(date = today.minusDays(it.id), mealType = MealType.DINNER, kind = SlotKind.COOK, mealId = it.id)
        }
        return KitchenSnapshot(
            now = now,
            zone = ZoneOffset.UTC,
            settings = Settings().toKitchenSettings(),
            ingredients = ingredientList,
            ingredientUnits = emptyList(),
            inventory = inventory,
            recipes = recipeList,
            recipeIngredients = lines,
            recipeCuisines = emptyList(),
            meals = meals,
            mealDishes = dishes,
            planSlots = slots,
        )
    }
}

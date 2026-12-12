package com.asmahood.sous.data.db.mapper

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.CookNote
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.GroceryCartEntry
import com.asmahood.sous.engine.model.GroceryDismissal
import com.asmahood.sous.engine.model.GroceryManualItem
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientAlias
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.InventoryEvent
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealSubstitution
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeStep
import com.asmahood.sous.engine.model.RecipeSuits
import com.asmahood.sous.engine.model.RecipeTag
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.model.SubstitutionPart
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.Tag
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousJUnitRunner
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Domain → entity → domain is lossless. Every field gets a distinct non-default
 * value so a swapped or dropped field fails.
 */
@RunWith(SousJUnitRunner::class)
class MappersTest {

    private val t1 = Instant.parse("2026-11-30T17:05:00Z")
    private val t2 = Instant.parse("2026-12-01T08:00:00Z")
    private val t3 = Instant.parse("2026-12-02T09:30:00Z")

    @Test
    fun catalog() {
        val category = Category(9, "Produce", 2, TrackingMode.LEVEL, BaseUnit.MILLILITRE, Location.FRIDGE, 1, 2, 3)
        assertEquals(category, category.toEntity().toModel())

        val ingredient = Ingredient(
            id = 4, name = "Eggs", categoryId = 9, trackingMode = TrackingMode.LEVEL, baseUnit = BaseUnit.EACH,
            eachUnitName = "egg", usualLocation = Location.FRIDGE, pantryDays = 1, fridgeDays = 2, freezerDays = 3,
            openedDays = 4, openedLocation = Location.FREEZER, neverExpires = true,
            shelfLifeSource = ShelfLifeSource.HEALTH_CANADA, protein = Protein.EGGS, keepStockedMin = 6.0,
            seedKey = "eggs", userModified = true,
        )
        assertEquals(ingredient, ingredient.toEntity().toModel())

        val alias = IngredientAlias(1, 4, "hen egg", isSeeded = true)
        assertEquals(alias, alias.toEntity().toModel())

        val unit = IngredientUnit(2, 4, "dozen", 12.0, isSeeded = true)
        assertEquals(unit, unit.toEntity().toModel())

        val nutrition = IngredientNutrition(
            4, 123, "Egg, raw", 50.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0, 11.0, 12.0,
            NutritionSource.USER,
        )
        assertEquals(nutrition, nutrition.toEntity().toModel())

        val substitution = Substitution(3, 4, 1.0, "egg", true, "binder", SubstitutionSource.AI, "egg-flax", true)
        assertEquals(substitution, substitution.toEntity().toModel())

        val part = SubstitutionPart(5, 3, 8, 15.0, "ml")
        assertEquals(part, part.toEntity().toModel())
    }

    @Test
    fun recipes() {
        val recipe = Recipe(
            id = 1, name = "Jerk rub", type = RecipeType.SPICE_RUB, servings = 6, prepMinutes = 10,
            cookMinutes = 20, photoPath = "p.jpg", mainProtein = Protein.CHICKEN, leftoversKeepDays = 3,
            freezesWell = true, seasoning = Seasoning.MARINATED, marinateMinHours = 2.0, marinateMaxHours = 24.0,
            source = RecipeSource.URL, sourceUrl = "https://example.com", createdAt = t1, updatedAt = t2,
        )
        assertEquals(recipe, recipe.toEntity().toModel())

        val line = RecipeIngredient(2, 1, 3, "2 tsp allspice", 4, 2.0, "tsp", "ground", optional = true)
        assertEquals(line, line.toEntity().toModel())

        val step = RecipeStep(3, 1, 4, "Mix")
        assertEquals(step, step.toEntity().toModel())

        val cuisine = Cuisine(5, "Jamaican", isSeeded = true)
        assertEquals(cuisine, cuisine.toEntity().toModel())
        assertEquals(RecipeCuisine(1, 5), RecipeCuisine(1, 5).toEntity().toModel())
        assertEquals(Tag(6, "spicy"), Tag(6, "spicy").toEntity().toModel())
        assertEquals(RecipeTag(1, 6), RecipeTag(1, 6).toEntity().toModel())
        assertEquals(RecipeSuits(1, Protein.PORK), RecipeSuits(1, Protein.PORK).toEntity().toModel())

        val note = CookNote(7, 1, 8, "less salt", t1, t2)
        assertEquals(note, note.toEntity().toModel())
    }

    @Test
    fun inventory() {
        val item = InventoryItem(
            id = 1, kind = InventoryKind.PREPARED, recipeId = 2, name = "Jerk rub", location = Location.PANTRY, level = Level.LOW,
            useBy = LocalDate.of(2027, 1, 1), useByUserSet = true, addedAt = t1, openedAt = t2, frozenAt = t3,
        )
        assertEquals(item, item.toEntity().toModel())

        val event = InventoryEvent(
            id = 3, occurredAt = t1, type = EventType.MOVE, inventoryItemId = 1, ingredientId = 4, mealId = 5,
            amountDelta = -1.5, levelAfter = Level.OUT, locationFrom = Location.FRIDGE, locationTo = Location.FREEZER,
            discardReason = DiscardReason.SPOILED, wasUseSoon = true, itemSnapshot = item, actionId = "a1",
        )
        assertEquals(event, event.toEntity().toModel())
    }

    @Test
    fun grocery() {
        val manual = GroceryManualItem(1, ingredientId = 2, amount = 3.0, unit = "g", note = "n", recipeId = 4, createdAt = t1)
        assertEquals(manual, manual.toEntity().toModel())

        val cart = GroceryCartEntry(5, manualItemId = 1, amountBought = 2.0, unit = "kg", tickedAt = t2)
        assertEquals(cart, cart.toEntity().toModel())

        val dismissal = GroceryDismissal(2, dismissedLevel = Level.LOW, dismissedAt = t3)
        assertEquals(dismissal, dismissal.toEntity().toModel())
    }

    @Test
    fun planning() {
        val meal = Meal(1, MealStatus.COOKED, 4, 2, t1, ratingDismissed = true, createdAt = t2)
        assertEquals(meal, meal.toEntity().toModel())

        val dish = MealDish(2, 1, 3, "Jerk chicken", DishRole.SIDE, Rating.MEH, t3)
        assertEquals(dish, dish.toEntity().toModel())

        val slot = PlanSlot(LocalDate.of(2026, 12, 1), MealType.LUNCH, SlotKind.LEFTOVERS, 1, 2, t1)
        assertEquals(slot, slot.toEntity().toModel())

        val substitution = MealSubstitution(1, 4, 5)
        assertEquals(substitution, substitution.toEntity().toModel())
    }
}

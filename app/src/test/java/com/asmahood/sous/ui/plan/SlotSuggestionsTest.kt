package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.score.Reasons
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.recipe
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlotSuggestionsTest {

    private val plan = PlanFixture()
    private val chicken = ingredient(1, "Chicken")
    private val spinach = ingredient(2, "Spinach")

    /** The fixture's kitchen with the plan really simulated, so stock is matched. */
    private fun kitchen(
        recipes: List<Recipe>,
        inventory: List<InventoryItem> = emptyList(),
        lines: List<RecipeIngredient> = emptyList(),
    ): KitchenState = plan.kitchen(
        recipes = recipes,
        ingredients = listOf(chicken, spinach),
        inventory = inventory,
        recipeIngredients = lines,
    ).let { it.copy(simulation = PlanSimulator.simulate(it.snapshot)) }

    private fun stock(id: Long, ingredientId: Long, grams: Double, useBy: LocalDate) = InventoryItem(
        id = id,
        kind = InventoryKind.INGREDIENT,
        ingredientId = ingredientId,
        location = Location.FRIDGE,
        amount = grams,
        useBy = useBy,
        addedAt = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC),
    )

    private fun line(id: Long, recipeId: Long, ingredientId: Long, grams: Double) = RecipeIngredient(
        id = id,
        recipeId = recipeId,
        position = id.toInt(),
        originalText = "x",
        ingredientId = ingredientId,
        amount = grams,
        unit = "g",
    )

    @Test
    fun `an empty slot suggests a handful of mains, ranked`() {
        val mains = (1L..7L).map { recipe(100 + it, "Main $it") }
        val kitchen = kitchen(mains + recipe(200, "Rice", RecipeType.SIDE) + recipe(300, "Cajun rub", RecipeType.SPICE_RUB))

        val suggestions = buildSlotSuggestions(ref(2, DINNER), kitchen)

        assertEquals(SLOT_SUGGESTIONS, suggestions.size)
        assertEquals((101L..105L).toList(), suggestions.map { it.recipeId })
        assertTrue(suggestions.all { it.bucket == Bucket.READY })
    }

    @Test
    fun `suggestions are matched at the slot's portions`() {
        // 200 g of chicken for 2 servings; 150 g in stock: enough for lunch (1 portion), not dinner (2).
        val kitchen = kitchen(
            recipes = listOf(recipe(100, "Chicken curry")),
            inventory = listOf(stock(1, 1, 150.0, TODAY.plusDays(10))),
            lines = listOf(line(1, 100, 1, 200.0)),
        )

        assertEquals(Bucket.READY, buildSlotSuggestions(ref(2, LUNCH), kitchen).single().bucket)
        assertTrue(buildSlotSuggestions(ref(2, DINNER), kitchen).single().bucket != Bucket.READY)
        assertEquals(1, buildSlotDetail(ref(2, LUNCH), buildWeeks(TODAY, 1, plan.entries(), kitchen), plan.entries(), kitchen).let { (it as SlotDetailUi.Empty).portions })
    }

    @Test
    fun `each suggestion carries its top reasons there, due-soon ingredients first`() {
        val kitchen = kitchen(
            recipes = listOf(recipe(100, "Chicken and spinach"), recipe(101, "Plain pasta")),
            inventory = listOf(stock(1, 1, 500.0, TODAY.plusDays(1)), stock(2, 2, 500.0, TODAY.plusDays(1))),
            lines = listOf(line(1, 100, 1, 200.0), line(2, 100, 2, 100.0)),
        )

        val suggestions = buildSlotSuggestions(ref(0, DINNER), kitchen).associateBy { it.recipeId }

        val curry = suggestions.getValue(100).reasons
        assertEquals(
            setOf("chicken", "spinach"),
            curry.filterIsInstance<ReasonUi.UsesSoon>().map { it.name }.toSet(),
        )
        assertTrue(curry.first() is ReasonUi.UsesSoon)
        assertTrue(curry.size <= Reasons.TOP_POSITIVES)
        assertEquals(listOf<ReasonUi>(ReasonUi.NeverTried), suggestions.getValue(101).reasons)
    }

    @Test
    fun `a significant drawback shows with the suggestion`() {
        // 90 minutes, over a 45-minute weeknight limit; the fixture's today is a Tuesday.
        val slow = recipe(100, "Slow stew", prepMinutes = 30, cookMinutes = 60)
        val base = kitchen(recipes = listOf(slow))
        val limited = base.copy(snapshot = base.snapshot.copy(settings = base.snapshot.settings.copy(maxCookMinutesWeeknight = 45)))

        val reasons = buildSlotSuggestions(ref(0, DINNER), limited).single().reasons

        assertTrue(ReasonUi.OverTime(90, weekend = false) in reasons)
        assertTrue(reasons.last().drawback)
    }

    @Test
    fun `no mains, no suggestions`() {
        val kitchen = kitchen(listOf(recipe(200, "Rice", RecipeType.SIDE)))

        assertTrue(buildSlotSuggestions(ref(1, LUNCH), kitchen).isEmpty())
    }
}

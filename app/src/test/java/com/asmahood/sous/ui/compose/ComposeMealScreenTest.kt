package com.asmahood.sous.ui.compose

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.compose.ComposedMeal
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.navigation.ComposeMeal
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.TODAY
import com.asmahood.sous.ui.plan.ref
import com.asmahood.sous.ui.recipes.askAiViewModel
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.recipe
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The compose-a-meal screen (#34 AC1-AC5) over [ComposeMealViewModel] and fake repositories. */
@RunWith(SousTestRunner::class)
@Config(qualifiers = "w411dp-h2400dp")
class ComposeMealScreenTest {

    @get:Rule(order = 0)
    val main = MainDispatcherRule(StandardTestDispatcher())

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ComponentActivity>(effectContext = main.dispatcher)

    private val kitchen = FakeKitchenStateRepository()
    private val tags = FakeTagRepository()
    private val fakePlan = FakePlanRepository()
    private val fixture = PlanFixture()

    private val tonight = ref(0, DINNER)
    private val closed = mutableListOf<Unit>()
    private val cooked = mutableListOf<ComposedMeal>()
    /** When to eat each meal cooked, as passed with it (#394). */
    private val eatAts = mutableListOf<Instant?>()

    /** 17:00 today, in UTC: when to eat is worked out from it. */
    private val fivePm: Instant = TODAY.atTime(17, 0).toInstant(ZoneOffset.UTC)
    private val clock = Clock.fixed(fivePm, ZoneOffset.UTC)
    private val planned = mutableListOf<ComposedMeal>()
    private val reviewed = mutableListOf<ComposedMeal>()

    // ---- The kitchen ----

    private val pasta = ingredient(1, "Pasta")
    private val tomato = ingredient(2, "Tomato")
    private val bread = ingredient(3, "Bread")
    private val rice = ingredient(4, "Rice")
    private val polenta = ingredient(5, "Polenta")
    private val tortilla = ingredient(6, "Tortilla")
    private val chicken = ingredient(7, "Chicken thigh")
    private val paprika = ingredient(8, "Paprika")
    private val basil = ingredient(9, "Basil")

    private val italian = Cuisine(10, "Italian")
    private val mexican = Cuisine(11, "Mexican")

    private val recipes: List<Recipe> = listOf(
        recipe(100, "Spaghetti"),
        recipe(102, "Tacos"),
        // Each comes with its default (#387).
        recipe(103, "Grilled chicken").copy(seasoning = Seasoning.RUBBED, defaultSeasoningId = 300),
        recipe(200, "Garlic bread", RecipeType.SIDE),
        recipe(201, "Plain rice", RecipeType.SIDE),
        recipe(203, "Polenta", RecipeType.SIDE).copy(seasoning = Seasoning.GLAZED, defaultSeasoningId = 400),
        recipe(300, "Paprika rub", RecipeType.SPICE_RUB),
        recipe(301, "Herb rub", RecipeType.SPICE_RUB),
        recipe(400, "Honey glaze", RecipeType.GLAZE),
    )

    private var nextLine = 1L

    private fun line(recipeId: Long, ingredientId: Long, grams: Double) =
        RecipeIngredient(nextLine, recipeId, nextLine.toInt(), "line $nextLine", ingredientId, amount = grams, unit = "g").also { nextLine++ }

    private val lines = listOf(
        line(100, pasta.id, 200.0), line(100, tomato.id, 200.0),
        line(102, tortilla.id, 200.0),
        line(103, chicken.id, 300.0),
        line(200, bread.id, 100.0),
        line(201, rice.id, 150.0),
        line(203, polenta.id, 150.0),
        line(300, paprika.id, 10.0),
        line(301, basil.id, 10.0),
        line(400, paprika.id, 10.0),
    )

    private val cuisines = listOf(
        RecipeCuisine(100, italian.id),
        RecipeCuisine(102, mexican.id),
        RecipeCuisine(200, italian.id),
        RecipeCuisine(203, italian.id),
    )

    private fun stock(ingredientId: Long, grams: Double) = InventoryItem(
        id = ingredientId,
        kind = InventoryKind.INGREDIENT,
        ingredientId = ingredientId,
        location = Location.FRIDGE,
        amount = grams,
        useBy = TODAY.plusDays(10),
        addedAt = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC),
    )

    // No polenta or basil: a meal with Polenta or the herb rub is short.
    private val inventory = listOf(
        stock(pasta.id, 400.0), stock(tomato.id, 400.0), stock(bread.id, 400.0), stock(rice.id, 400.0),
        stock(tortilla.id, 400.0), stock(chicken.id, 1000.0), stock(paprika.id, 100.0),
    )

    private fun state(): KitchenState = fixture.kitchen(
        recipes = recipes,
        ingredients = listOf(pasta, tomato, bread, rice, polenta, tortilla, chicken, paprika, basil),
        inventory = inventory,
        recipeIngredients = lines,
        recipeCuisines = cuisines,
    ).let { it.copy(simulation = PlanSimulator.simulate(it.snapshot)) }

    private fun show(route: ComposeMeal = ComposeMeal(tonight), kitchenState: KitchenState? = state(), emitCuisines: Boolean = true) {
        kitchen.state.value = kitchenState
        if (emitCuisines) tags.cuisines.tryEmit(listOf(italian, mexican))
        val viewModel = ComposeMealViewModel(route, kitchen, tags, fakePlan, main.dispatcher, clock)
        val askAi = askAiViewModel()
        composeRule.setContent {
            SousTheme {
                ComposeMealScreen(
                    onClose = { closed += Unit },
                    onCookNow = { meal, eatAt ->
                        cooked += meal
                        eatAts += eatAt
                    },
                    onAddToPlan = { planned += it },
                    onStraightToReview = { reviewed += it },
                    viewModel = viewModel,
                    askAiViewModel = askAi,
                )
            }
        }
    }

    private fun text(value: String) = composeRule.onNodeWithText(value)

    private fun assertGone(value: String) = composeRule.onNode(hasText(value)).assertDoesNotExist()

    // ---- Start (AC1, AC2) ----

    @Test
    fun `loading until the kitchen state is computed`() {
        show(kitchenState = null)
        text("Compose a meal").assertIsDisplayed()
        assertGone("Any cuisine")
    }

    @Test
    fun `the start lists the cuisines and every main with its bucket`() {
        show()
        text("Today · Dinner").assertIsDisplayed()
        text("Any cuisine").assertIsSelected()
        text("Italian").assertIsNotSelected()
        text("Spaghetti").assertIsDisplayed()
        text("Tacos").assertIsDisplayed()
        text("Grilled chicken").assertIsDisplayed()
        // No action until a main is picked.
        assertGone("Cook now")
        composeRule.onNodeWithContentDescription("More options").assertDoesNotExist()
    }

    @Test
    fun `a cuisine filters the mains and tapping it again goes back to any`() {
        show()
        text("Italian").performClick()

        text("Italian").assertIsSelected()
        text("Italian mains").assertIsDisplayed()
        text("Spaghetti").assertIsDisplayed()
        assertGone("Tacos")

        text("Italian").performClick()
        text("Tacos").assertIsDisplayed()
    }

    @Test
    fun `the search filters the mains and says when nothing matches`() {
        show()
        text("Search mains").performTextInput("taco")
        text("Tacos").assertIsDisplayed()
        assertGone("Spaghetti")

        text("taco").performTextInput("z")
        text("No mains match \"tacoz\"").assertIsDisplayed()
    }

    // ---- The meal (AC2, AC3, AC5) ----

    @Test
    fun `picking a main shows its sides, untagged ones going with anything`() {
        show(ComposeMeal(tonight, cuisineId = italian.id))
        text("Spaghetti").performClick()

        text("Main").assertIsDisplayed()
        text("Change").assertIsDisplayed()
        text("Suggested sides").assertIsDisplayed()
        text("Garlic bread").assertIsDisplayed()
        text("Polenta").assertIsDisplayed()
        // Plain rice has no cuisine; Garlic bread and Polenta are Italian.
        composeRule.onAllNodes(hasText("Goes with anything")).assertCountEquals(1)
        assertGone("Tacos")
    }

    @Test
    fun `tapping a side adds it to the meal and again takes it off`() {
        show(ComposeMeal(tonight, mainId = 100))
        text("Garlic bread").performClick()
        text("Sides in the meal").assertIsDisplayed()

        text("Garlic bread").performClick()
        assertGone("Sides in the meal")
    }

    @Test
    fun `the combined bucket shows what's missing`() {
        show(ComposeMeal(tonight, mainId = 100))
        text("This meal").assertIsDisplayed()
        text("Everything's in the kitchen.").assertIsDisplayed()

        text("Polenta").performClick()

        text("Missing: Polenta").assertIsDisplayed()
    }

    @Test
    fun `the portions stepper scales the meal and stops at one`() {
        show(ComposeMeal(tonight, mainId = 100))
        text("2").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Fewer portions").performClick()
        text("1").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Fewer portions").assertIsNotEnabled()

        composeRule.onNodeWithContentDescription("More portions").performClick()
        composeRule.onNodeWithContentDescription("More portions").performClick()
        composeRule.onNodeWithContentDescription("More portions").performClick()
        text("4").assertIsDisplayed()
        // Spaghetti's tomato covers 4 portions; the bucket stays ready.
        text("Everything's in the kitchen.").assertIsDisplayed()

        text("Add to plan").performClick()
        assertEquals(4, planned.single().portions)
    }

    @Test
    fun `a cuisine changed after picking the main flags it`() {
        show(ComposeMeal(tonight, cuisineId = italian.id))
        text("Spaghetti").performClick()
        assertGone("Not Mexican. Sides follow Mexican.")

        text("Garlic bread").performClick()

        text("Mexican").performClick()

        text("Spaghetti").assertIsDisplayed()
        text("Not Mexican. Sides follow Mexican.").assertIsDisplayed()
        // Garlic bread stays in the meal but is Italian, not untagged: only Plain rice goes with anything.
        text("Garlic bread").assertIsDisplayed()
        composeRule.onAllNodes(hasText("Goes with anything")).assertCountEquals(1)
    }

    @Test
    fun `a cuisine chosen off-screen is scrolled into view`() {
        val many = (1..15L).map { Cuisine(500 + it, "Cuisine $it") }
        tags.cuisines.tryEmit(many)
        show(ComposeMeal(tonight, cuisineId = 515), emitCuisines = false)

        text("Cuisine 15").assertIsDisplayed().assertIsSelected()
    }

    // ---- Rub or marinade (AC4) ----

    @Test
    fun `a rubbed main offers its rub, picked in the seasoning picker`() {
        show(ComposeMeal(tonight, mainId = 103))
        text("Rub").assertIsDisplayed()
        text("Paprika rub").performClick()

        text("Choose a rub").assertIsDisplayed()
        text("Herb rub").performClick()

        assertGone("Choose a rub")
        text("Herb rub").assertIsDisplayed()
        text("Missing: Basil").assertIsDisplayed()
    }

    @Test
    fun `a glazed side shows its Glaze under it, picked in its own picker`() {
        show(ComposeMeal(tonight, mainId = 100))
        text("Polenta").performClick()

        text("Glaze").assertIsDisplayed()
        text("Honey glaze").performClick()

        text("Choose a glaze").assertIsDisplayed()
    }

    @Test
    fun `a main that isn't rubbed or marinated has no seasoning row`() {
        show(ComposeMeal(tonight, mainId = 100))
        assertGone("Rub")
        assertGone("Marinade")
    }

    // ---- Actions and back ----

    @Test
    fun `cook now and add to plan pass the meal as composed`() {
        show(ComposeMeal(tonight, mainId = 103))
        text("Garlic bread").performClick()
        text("Cook now").assertIsEnabled().performClick()
        text("Start cooking").performClick()
        text("Add to plan").performClick()

        val meal = ComposedMeal(103, listOf(200), 300, 2)
        assertEquals(listOf(meal), cooked)
        assertEquals(listOf(meal), planned)
    }

    // ---- Cook now and Eat at (#394) ----

    @Test
    fun `cook now with a side asks when to eat, then starts cooking at that time`() {
        show(ComposeMeal(tonight, mainId = 103))
        text("Garlic bread").performClick()
        assertGone("Eat at")
        text("Cook now").performClick()

        text("When do you want to eat?").assertIsDisplayed()
        text("Now").assertIsSelected()
        text("In 1 hour").performClick()
        text("In 1 hour").assertIsSelected()
        text("Start cooking").performClick()

        assertEquals(listOf(ComposedMeal(103, listOf(200), 300, 2)), cooked)
        assertEquals(listOf<Instant?>(fivePm.plusSeconds(3600)), eatAts)
        assertGone("When do you want to eat?")
    }

    @Test
    fun `cook now with the main alone goes straight to cook mode, with no eat time`() {
        show(ComposeMeal(tonight, mainId = 100))
        text("Cook now").performClick()

        assertGone("When do you want to eat?")
        assertEquals(listOf(ComposedMeal(100, emptyList(), null, 2)), cooked)
        assertEquals(listOf<Instant?>(null), eatAts)
    }

    @Test
    fun `cooking now, start cooking leads and eat at shows once a side is picked`() {
        show(ComposeMeal(cookNow = true, mainId = 103))
        text("Start cooking").assertIsDisplayed()
        assertGone("Cook now")
        text("Add to plan").assertIsEnabled()
        assertGone("Eat at")

        text("Garlic bread").performClick()
        text("Eat at").assertIsDisplayed()
        text("Now").assertIsSelected()
        text("In 1 hour").assertIsNotSelected()
        text("Pick a time").assertIsDisplayed()

        text("Start cooking").performClick()
        // Without a slot it's today's, at that slot's portions.
        assertEquals(listOf(103L to listOf(200L)), cooked.map { it.mainId to it.sideIds })
        assertEquals(listOf<Instant?>(fivePm), eatAts)
    }

    @Test
    fun `pick a time opens the time picker`() {
        show(ComposeMeal(cookNow = true, mainId = 103))
        text("Garlic bread").performClick()
        text("Pick a time").performClick()

        text("OK").assertIsDisplayed()
        text("Cancel").performClick()
        assertGone("OK")
        text("Now").assertIsSelected()
    }

    @Test
    fun `straight to review in the overflow passes the meal as composed`() {
        show(ComposeMeal(tonight, mainId = 103))
        text("Garlic bread").performClick()
        composeRule.onNodeWithContentDescription("More options").performClick()
        text("Straight to review").assertIsEnabled().performClick()

        assertEquals(listOf(ComposedMeal(103, listOf(200), 300, 2)), reviewed)
        assertEquals(emptyList<ComposedMeal>(), cooked)
        assertGone("Straight to review")
    }

    @Test
    fun `back from the meal returns to the mains and close leaves`() {
        show(ComposeMeal(tonight, mainId = 100))
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

        text("Search mains").assertIsDisplayed()
        text("Tacos").assertIsDisplayed()
        assertEquals(0, closed.size)

        composeRule.onNodeWithContentDescription("Close").performClick()
        assertEquals(1, closed.size)
    }

    @Test
    fun `pick a time starts an hour from now, rounded up to 5 minutes, and no later than 23_55`() {
        assertEquals(LocalTime.of(18, 0), pickTimeStart(LocalTime.of(17, 0)))
        assertEquals(LocalTime.of(18, 35), pickTimeStart(LocalTime.of(17, 31, 10)))
        assertEquals(LocalTime.of(23, 55), pickTimeStart(LocalTime.of(22, 55)))
        assertEquals(LocalTime.of(23, 55), pickTimeStart(LocalTime.of(22, 56)))
        assertEquals(LocalTime.of(23, 55), pickTimeStart(LocalTime.of(23, 36)))
        assertEquals(LocalTime.of(23, 55), pickTimeStart(LocalTime.of(23, 59, 59)))
    }
}

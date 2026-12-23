package com.asmahood.sous.data.kitchen

import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.mapper.toEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.score.ScoreFactor
import com.asmahood.sous.engine.snapshot.NutritionPreferences
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The shared kitchen state over a real database: what it reads, how it
 * matches and ranks, and when it recomputes. Runs on the test dispatcher,
 * so the debounce and the waits are virtual time.
 */
@RunWith(SousTestRunner::class)
class KitchenStateRepositoryTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.close()

    private fun KitchenState.names() = suggestions.map { it.match.recipe.recipe.name }

    private fun KitchenState.bucketOf(recipeId: Long) = matches.getValue(recipeId).bucket

    // ---- Matching and ranking ----

    @Test
    fun `mains and sides are ranked by bucket then score then name`() = runTest(dispatcher) {
        val state = f.awaitState()

        assertEquals(listOf("Garlic bread", "Garlic chicken", "Chicken stew", "Big feast"), state.names())
        assertEquals(listOf(f.garlicBread, f.garlicChicken), state.inBucket(Bucket.READY).map { it.match.recipe.recipe.id })
        assertEquals(Bucket.ALMOST, state.suggestion(f.chickenStew)!!.match.bucket)
        assertEquals(2, state.suggestion(f.chickenStew)!!.match.missingCount)
        assertEquals(Bucket.NEEDS_SHOPPING, state.suggestion(f.bigFeast)!!.match.bucket)
        assertEquals(f.today, state.today)
    }

    @Test
    fun `rubs and marinades are matched but not suggested`() = runTest(dispatcher) {
        val state = f.awaitState()

        assertNull(state.suggestion(f.cajunRub))
        assertEquals(Bucket.ALMOST, state.bucketOf(f.cajunRub))
        assertEquals(
            setOf(f.garlicChicken, f.chickenStew, f.bigFeast, f.garlicBread, f.cajunRub),
            state.matches.keys,
        )
    }

    @Test
    fun `a rubbed main is matched and suggested with its pre-selected rub`() = runTest(dispatcher) {
        val chicken = f.db.planDao().getRecipes(listOf(f.garlicChicken)).single()
        f.db.recipeDao().update(chicken.copy(seasoning = Seasoning.RUBBED, defaultSeasoningId = f.cajunRub))

        val state = f.awaitState { it.snapshot.recipe(f.garlicChicken)?.defaultSeasoningId == f.cajunRub }

        val match = state.suggestion(f.garlicChicken)!!.match
        assertSame(match, state.matches.getValue(f.garlicChicken))
        assertEquals(f.cajunRub, match.seasoning?.recipe?.id)
        // The rub's oil is missing: the chicken is no longer Ready on its own.
        assertEquals(Bucket.ALMOST, match.bucket)
        assertNull(state.matches.getValue(f.chickenStew).seasoning)
    }

    @Test
    fun `a rub's suits are loaded, and the rub a main comes with is kept whatever it suits (#387)`() = runTest(dispatcher) {
        val chicken = f.db.planDao().getRecipes(listOf(f.garlicChicken)).single()
        f.db.recipeDao().update(chicken.copy(seasoning = Seasoning.RUBBED, mainProtein = Protein.CHICKEN, defaultSeasoningId = f.cajunRub))
        f.awaitState { it.matches.getValue(f.garlicChicken).seasoning != null }

        f.db.recipeDao().insertSuits(listOf(RecipeSuitsEntity(f.cajunRub, Protein.BEEF)))

        val state = f.awaitState { it.snapshot.suitsOf(f.cajunRub).isNotEmpty() }
        assertEquals(setOf(Protein.BEEF), state.snapshot.suitsOf(f.cajunRub))
        assertEquals(f.cajunRub, state.matches.getValue(f.garlicChicken).seasoning?.recipe?.id)
    }

    @Test
    fun `a rubbed main never used and coming with nothing is matched alone (#387)`() = runTest(dispatcher) {
        val chicken = f.db.planDao().getRecipes(listOf(f.garlicChicken)).single()
        f.db.recipeDao().update(chicken.copy(seasoning = Seasoning.RUBBED))

        val state = f.awaitState { it.snapshot.recipe(f.garlicChicken)?.seasoning == Seasoning.RUBBED }

        assertNull(state.matches.getValue(f.garlicChicken).seasoning)
        assertEquals(Bucket.READY, state.bucketOf(f.garlicChicken))
    }

    @Test
    fun `recipes are matched at the household dinner portions`() = runTest(dispatcher) {
        f.setSettings { it.copy(dinnerPortions = 4) }

        val state = f.awaitState()

        // 1000 g of chicken needed, 600 g in stock.
        assertEquals(4, state.portions)
        assertEquals(4, state.matches.getValue(f.garlicChicken).recipe.portions)
        assertEquals(Bucket.ALMOST, state.bucketOf(f.garlicChicken))
    }

    @Test
    fun `today's dinner slot overrides the household portions`() = runTest(dispatcher) {
        f.portionsOverride(f.today, portions = 6)

        val state = f.awaitState()

        assertEquals(6, state.portions)
        assertEquals(Bucket.ALMOST, state.bucketOf(f.garlicChicken))
    }

    @Test
    fun `today's empty dinner slot's portions override the household portions`() = runTest(dispatcher) {
        f.emptySlotPortions(f.today, portions = 6)

        val state = f.awaitState()

        assertEquals(6, state.portions)
        assertEquals(6, state.matches.getValue(f.garlicChicken).recipe.portions)
        assertEquals(Bucket.ALMOST, state.bucketOf(f.garlicChicken))
    }

    @Test
    fun `a planned meal reserves stock so recipes cooked now can't use it`() = runTest(dispatcher) {
        f.awaitState { it.bucketOf(f.garlicChicken) == Bucket.READY }

        f.meal(f.chickenStew, MealStatus.PLANNED, f.today.plusDays(1))

        // The stew is planned for 4 portions: it reserves all 600 g.
        val state = f.awaitState { it.bucketOf(f.garlicChicken) == Bucket.ALMOST }
        assertEquals(0.0, state.simulation.availableNow(f.inventory.chicken).amount, 1e-9)
        val chicken = state.matches.getValue(f.garlicChicken).lines.first()
        assertEquals(LineStatus.Missing, chicken.status)
        assertEquals(1, chicken.reserved.size)
    }

    // ---- Computed now ----

    @Test
    fun `computeNow reads what is stored now, with the clock's now, without a collector`() = runTest(dispatcher) {
        f.meal(f.garlicChicken, MealStatus.PLANNED, f.today)
        val later = f.clock.now.plusSeconds(3600)
        f.clock.now = later

        val state = f.repository.computeNow()

        assertEquals(later, state.snapshot.now)
        assertEquals(1, state.snapshot.meals.size)
    }

    // ---- What's read ----

    @Test
    fun `all cooked history is read so old cooks and ratings still count`() = runTest(dispatcher) {
        f.meal(f.garlicChicken, MealStatus.COOKED, f.today.minusDays(40), Rating.DOWN)

        val state = f.awaitState { it.snapshot.meals.isNotEmpty() }

        val score = state.suggestion(f.garlicChicken)!!.score
        assertEquals(0.0, score.pointsFor(ScoreFactor.NEVER_COOKED), 0.0)
        assertTrue(score.pointsFor(ScoreFactor.NOT_COOKED_LATELY) > 0)
        assertTrue(score.pointsFor(ScoreFactor.RATING) < 0)
        assertEquals(f.today.minusDays(40), state.snapshot.historyOf(f.garlicChicken).lastCookedOn)
    }

    @Test
    fun `missed planned meals are read with their cook slots, past leftover slots aren't`() = runTest(dispatcher) {
        val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today.minusDays(2))
        val missed = f.meal(f.chickenStew, MealStatus.PLANNED, f.today.minusDays(1))
        val upcoming = f.meal(f.chickenStew, MealStatus.PLANNED, f.today)
        f.db.runInTransaction {
            f.meals.slot(cooked, f.today.minusDays(1), kind = SlotKind.LEFTOVERS, type = com.asmahood.sous.engine.model.MealType.LUNCH)
        }

        val state = f.awaitState { it.snapshot.meals.size == 3 }

        assertEquals(setOf(cooked, missed, upcoming), state.snapshot.meals.map { it.id }.toSet())
        assertEquals(setOf(cooked, missed, upcoming), state.snapshot.mealDishes.map { it.mealId }.toSet())
        assertEquals(
            listOf(f.today.minusDays(2) to SlotKind.COOK, f.today.minusDays(1) to SlotKind.COOK, f.today to SlotKind.COOK),
            state.snapshot.planSlots.map { it.date to it.kind },
        )
        // Mark as cooked finds the missed meal's slot.
        assertEquals(f.today.minusDays(1), state.snapshot.cookSlotOf(missed)?.date)
    }

    @Test
    fun `a missed planned meal reserves nothing and doesn't change What can I make`() = runTest(dispatcher) {
        val before = f.awaitState { it.bucketOf(f.garlicChicken) == Bucket.READY }

        // Planned yesterday for 4 portions: had it been upcoming it would reserve all the chicken.
        val missed = f.meal(f.chickenStew, MealStatus.PLANNED, f.today.minusDays(1))

        val state = f.awaitState { state -> missed in state.snapshot.meals.map { it.id } }
        assertEquals(Bucket.READY, state.bucketOf(f.garlicChicken))
        assertEquals(
            before.simulation.availableNow(f.inventory.chicken).amount,
            state.simulation.availableNow(f.inventory.chicken).amount,
            1e-9,
        )
        assertTrue(state.matches.getValue(f.garlicChicken).lines.all { it.reserved.isEmpty() })
        assertEquals(before.names(), state.names())
    }

    @Test
    fun `settings and the clock are mapped into the snapshot`() = runTest(dispatcher) {
        f.setSettings { it.copy(useSoonWindowDays = 4, maxCookMinutesWeeknight = null) }

        val state = f.awaitState { it.snapshot.settings.useSoonWindowDays == 4 }

        assertNull(state.snapshot.settings.maxCookMinutesWeeknight)
        assertEquals(f.clock.now, state.snapshot.now)
        assertEquals(f.clock.zone, state.snapshot.zone)
    }

    // ---- Recompute triggers ----

    @Test
    fun `inventory, recipe and settings changes recompute the state`() = runTest(dispatcher) {
        f.awaitState { it.bucketOf(f.chickenStew) == Bucket.ALMOST }

        f.batch(f.inventory.cannedTomatoes, 3.0, useBy = f.today.plusDays(100), location = com.asmahood.sous.engine.model.Location.PANTRY)
        f.awaitState { it.matches.getValue(f.chickenStew).missingCount == 1 }

        val line = f.db.recipeDao().getIngredients(f.garlicChicken).first { it.id == f.garlicChickenChickenLine }
        f.db.recipeDao().updateIngredients(listOf(line.copy(amount = 1000.0)))
        f.awaitState { it.bucketOf(f.garlicChicken) == Bucket.ALMOST }

        f.setSettings { it.copy(dinnerPortions = 1) }
        f.awaitState { it.portions == 1 && it.bucketOf(f.garlicChicken) == Bucket.READY }
    }

    private fun KitchenState.proteinOf(recipeId: Long) = snapshot.nutritionOf(recipeId)?.perServing?.amount(Nutrient.PROTEIN)

    @Test
    fun `linking and unlinking an ingredient's nutrition recomputes the state`() = runTest(dispatcher) {
        val first = f.awaitState()
        assertNull(first.proteinOf(f.garlicChicken))

        // 500 g chicken at 25 g protein per 100 g, over 2 servings.
        val chicken = IngredientNutrition(ingredientId = f.inventory.chicken, proteinG = 25.0, source = NutritionSource.SEED).toEntity()
        f.db.ingredientNutritionDao().upsert(chicken)
        val linked = f.awaitState { it.proteinOf(f.garlicChicken) != null }
        assertEquals(62.5, linked.proteinOf(f.garlicChicken)!!, 1e-9)
        assertEquals(listOf(chicken.toModel()), linked.snapshot.ingredientNutrition)
        assertEquals(listOf(NutritionBadge.HIGH_PROTEIN), linked.snapshot.nutritionOf(f.garlicChicken)!!.badges)

        f.db.ingredientNutritionDao().delete(chicken)
        f.awaitState { it.proteinOf(f.garlicChicken) == null && it.snapshot.ingredientNutrition.isEmpty() }
    }

    @Test
    fun `nutrition preference changes recompute the state`() = runTest(dispatcher) {
        f.db.ingredientNutritionDao().upsert(
            IngredientNutrition(ingredientId = f.inventory.chicken, proteinG = 25.0, source = NutritionSource.SEED).toEntity(),
        )
        f.awaitState { it.proteinOf(f.garlicChicken) != null }

        f.setSettings {
            it.copy(favourNutrients = setOf(Nutrient.FIBRE), goEasyNutrients = setOf(Nutrient.SODIUM), proteinThresholdGrams = 70)
        }

        val state = f.awaitState { it.snapshot.settings.nutrition.proteinThresholdGrams == 70 }
        assertEquals(NutritionPreferences(setOf(Nutrient.FIBRE), setOf(Nutrient.SODIUM), 70), state.snapshot.settings.nutrition)
        assertEquals(emptyList<NutritionBadge>(), state.snapshot.nutritionOf(f.garlicChicken)!!.badges)
    }

    @Test
    fun `a collector arriving after the first state was computed gets it without a recompute`() = runTest(dispatcher) {
        // Like the app's start-up warm-up: collect until the first state, then leave.
        val warm = f.awaitState()
        f.clock.now = f.clock.now.plusSeconds(60)

        // Like Today subscribing within the stop timeout.
        val late = f.awaitState()

        assertSame(warm, late)
    }

    @Test
    fun `writes to tables the snapshot doesn't read don't recompute`() = runTest(dispatcher) {
        val collector = backgroundScope.launch { f.repository.state.collect {} }
        val first = f.awaitState()
        f.clock.now = f.clock.now.plusSeconds(60)

        f.db.cuisineDao().insert(CuisineEntity(name = "Cajun", isSeeded = false))
        delay(700)

        assertEquals(first.snapshot.now, f.repository.state.value!!.snapshot.now)
        // A write it does read picks up the moved clock.
        f.level(f.inventory.oil, com.asmahood.sous.engine.model.Level.LOW)
        f.awaitState { it.snapshot.now == f.clock.now }
        collector.cancel()
    }

    @Test
    fun `settings the engine doesn't read don't recompute`() = runTest(dispatcher) {
        val collector = backgroundScope.launch { f.repository.state.collect {} }
        val first = f.awaitState()
        f.clock.now = f.clock.now.plusSeconds(60)

        f.setSettings { it.copy(groceryCategoryOrder = listOf(3L, 1L), setupCompleted = true) }
        delay(700)

        assertSame(first, f.repository.state.value)
        // A setting it does read picks up the moved clock.
        f.setSettings { it.copy(useSoonWindowDays = 5) }
        f.awaitState { it.snapshot.now == f.clock.now && it.snapshot.settings.useSoonWindowDays == 5 }
        collector.cancel()
    }

    @Test
    fun `a burst of writes is computed once`() = runTest(dispatcher) {
        val seen = mutableListOf<KitchenState>()
        val collector = backgroundScope.launch { f.repository.state.filterNotNull().collect { seen += it } }
        f.awaitState()

        repeat(5) { f.batch(f.inventory.salsa, 10.0, useBy = f.today.plusDays(20)) }
        f.awaitState { salsaBatches(it) == 5 }
        delay(500)
        collector.cancel()

        assertEquals(listOf(0, 5), seen.map(::salsaBatches).distinct())
    }

    private fun salsaBatches(state: KitchenState) = state.snapshot.batchesOf(f.inventory.salsa).size

    @Test
    fun `a new day recomputes without any write`() = runTest(dispatcher) {
        f.clock.now = Instant.parse("2026-12-02T23:59:30Z")
        f.batch(f.inventory.salsa, 200.0, useBy = f.today)
        val before = f.awaitState { it.snapshot.batchesOf(f.inventory.salsa).isNotEmpty() }
        assertEquals(200.0, before.simulation.availableNow(f.inventory.salsa).amount, 1e-9)

        f.clock.now = Instant.parse("2026-12-03T00:00:10Z")
        f.days.value = f.today.plusDays(1)

        val after = f.awaitState { it.today == f.today.plusDays(1) }
        assertEquals(0.0, after.simulation.availableNow(f.inventory.salsa).amount, 1e-9)
    }

    // ---- One recipe at any portions ----

    @Test
    fun `observeMatch matches one recipe at the portions asked for`() = runTest(dispatcher) {
        val two = f.repository.observeMatch(f.garlicChicken, 2).first()!!
        val four = f.repository.observeMatch(f.garlicChicken, 4).first()!!

        assertTrue(two.lines.first().status is LineStatus.InStock)
        assertTrue(four.lines.first().status is LineStatus.Short)
        assertEquals(4, four.recipe.portions)
        assertNull(f.repository.observeMatch(999L, 2).first())
    }

    @Test
    fun `observeMatch follows state changes`() = runTest(dispatcher) {
        f.repository.observeMatch(f.chickenStew, 2).first { it!!.missingCount == 2 }

        f.batch(f.inventory.salsa, 500.0, useBy = f.today.plusDays(20))

        f.repository.observeMatch(f.chickenStew, 2).first { it!!.missingCount == 1 }
    }

    @Test
    fun `observeMatch for a planned meal counts its own reservations as available`() = runTest(dispatcher) {
        // 4 portions of garlic chicken reserve all 600 g of chicken.
        val mealId = f.meal(f.garlicChicken, MealStatus.PLANNED, f.today.plusDays(1))

        val plain = f.repository.observeMatch(f.garlicChicken, 2).first { it!!.lines.first().reserved.isNotEmpty() }!!
        val forMeal = f.repository.observeMatch(f.garlicChicken, 2, forMealId = mealId).first()!!

        assertEquals(LineStatus.Missing, plain.lines.first().status)
        assertTrue(forMeal.lines.first().status is LineStatus.InStock)
        assertTrue(forMeal.lines.first().reserved.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `observeMatch needs at least one portion`() {
        f.repository.observeMatch(f.garlicChicken, 0)
    }

    // ---- Substitutions ----

    @Test
    fun `load reads visible substitutions with their parts, the snapshot meals' choices and buy-original`() = runTest(dispatcher) {
        val i = f.inventory
        val visible = f.substitution(i.salsa, 1.0, "ml", KitchenFixture.Line(i.soySauce, 1.0, "ml"))
        f.substitution(i.salsa, 1.0, "ml", KitchenFixture.Line(i.oil, 1.0, "ml"), hidden = true)
        val planned = f.meal(f.garlicChicken, MealStatus.PLANNED, f.today.plusDays(1))
        val offPlan = f.meals.meal(MealStatus.PLANNED) // no cook slot: not a snapshot meal
        f.db.runInTransaction {
            val sql = f.db.openHelper.writableDatabase
            for (meal in listOf(planned, offPlan)) {
                sql.execSQL(
                    "INSERT INTO meal_substitution (meal_id, recipe_ingredient_id, substitution_id) VALUES (?, ?, ?)",
                    arrayOf<Any>(meal, f.garlicChickenChickenLine, visible),
                )
            }
            sql.execSQL("INSERT INTO grocery_buy_original (meal_id, ingredient_id) VALUES (?, ?)", arrayOf<Any>(planned, i.salsa))
        }

        val rows = f.db.kitchenStateDao().load(f.today)

        assertEquals(listOf(visible), rows.substitutions.map { it.id })
        assertEquals(listOf(visible to i.soySauce), rows.substitutionParts.map { it.substitutionId to it.ingredientId })
        assertEquals(listOf(planned), rows.mealSubstitutions.map { it.mealId })
        assertEquals(listOf(planned to i.salsa), rows.buyOriginal.map { it.mealId to it.ingredientId })
    }

    @Test
    fun `the state carries the buy-original choices`() = runTest(dispatcher) {
        val i = f.inventory
        val planned = f.meal(f.garlicChicken, MealStatus.PLANNED, f.today.plusDays(1))
        f.awaitState { it.buyOriginal.isEmpty() }

        f.db.groceryDao().insertBuyOriginal(GroceryBuyOriginalEntity(mealId = planned, ingredientId = i.salsa))

        val state = f.awaitState { it.buyOriginal.isNotEmpty() }
        assertEquals(setOf(BuyOriginal(planned, i.salsa)), state.buyOriginal)
        assertTrue(state.buysOriginal(planned, i.salsa))
        assertFalse(state.buysOriginal(planned, i.soySauce))
    }

    @Test
    fun `a substitute in stock covers a missing line, and the state follows substitution changes`() = runTest(dispatcher) {
        val i = f.inventory
        f.level(i.soySauce, Level.FULL)
        f.awaitState { it.matches.getValue(f.chickenStew).missingCount == 2 }

        val id = f.substitution(i.salsa, 1.0, "ml", KitchenFixture.Line(i.soySauce, 1.0, "ml"))
        val covered = f.awaitState { it.matches.getValue(f.chickenStew).missingCount == 1 }
        val salsa = covered.matches.getValue(f.chickenStew).lines.single { it.line.source.ingredient.id == i.salsa }
        assertEquals(id, (salsa.status as LineStatus.Substitute).option.substitution.id)

        f.db.substitutionDao().setHidden(id, hidden = true)
        f.awaitState { it.matches.getValue(f.chickenStew).missingCount == 2 }
    }
}

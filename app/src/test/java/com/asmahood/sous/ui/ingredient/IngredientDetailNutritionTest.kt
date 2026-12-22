package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.catalog.ResetIngredientResult
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.catalog.FakeNutritionRepository
import com.asmahood.sous.ui.catalog.FakeNutritionRepository.Companion.food
import com.asmahood.sous.ui.catalog.FakeNutritionRepository.Companion.toNutrition
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The ingredient detail's Nutrition section (#276): nutrition, badges, the CNF link and the gram prompt. */
@RunWith(SousTestRunner::class)
class IngredientDetailNutritionTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeCatalogRepository()
    private val fakeNutrition = FakeNutritionRepository()
    private val settings = FakeSettingsRepository(Settings(proteinThresholdGrams = 20))
    private lateinit var subject: IngredientDetailViewModel
    private val received = mutableListOf<DetailEvent>()

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = settle().let { subject }

    /** The nutrition fake, likewise: what it recorded, and its data set, after the work queued so far. */
    private val nutritionRepository get() = settle().let { fakeNutrition }

    /** The events so far, once the work queued so far has run. */
    private val events: List<DetailEvent> get() = settle().let { received }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val produce = Category(
        id = 1,
        name = "Produce",
        sortOrder = 0,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.GRAM,
        defaultLocation = Location.FRIDGE,
    )

    /** Seeded, in grams. */
    private val lentils = ingredient(1, "Lentils", BaseUnit.GRAM, seedKey = "lentils")

    /** Custom, counted in eggs, with no weight. */
    private val duckEgg = ingredient(2, "Duck egg", BaseUnit.EACH, eachUnitName = "egg")

    /** Custom, in millilitres, with a weight. */
    private val syrup = ingredient(3, "Maple syrup", BaseUnit.MILLILITRE)

    // Per 100 g: 9 g protein, 8 g fibre, 2 mg sodium.
    private val cookedLentils = food(100, "Lentils, boiled", servingGrams = 198.0, servingLabel = "250ml", proteinG = 9.0, fibreG = 8.0, sodiumMg = 2.0)
    private val redLentils = food(101, "Lentils, red, raw", servingGrams = 50.0, servingLabel = "50g", proteinG = 24.0)
    private val egg = food(200, "Egg, duck, whole, raw", servingGrams = 70.0, servingLabel = "70g", proteinG = 13.0)

    init {
        repository.catalog.value = listOf(CategoryWithIngredients(produce, listOf(lentils, duckEgg, syrup)))
        repository.details.value = mapOf(
            lentils.id to detail(lentils),
            duckEgg.id to detail(duckEgg),
            syrup.id to detail(syrup, IngredientUnit(1, syrup.id, "g", 0.75)),
        )
        nutritionRepository.foods = listOf(cookedLentils, redLentils, egg)
        nutritionRepository.nutrition.value = mapOf(
            lentils.id to cookedLentils.toNutrition(lentils.id, NutritionSource.SEED),
            duckEgg.id to egg.toNutrition(duckEgg.id),
            syrup.id to egg.toNutrition(syrup.id),
        )
    }

    private fun test(id: Long = lentils.id, block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        subject = IngredientDetailViewModel(
            SavedStateHandle(mapOf("ingredientId" to id)),
            repository,
            FakeSubstitutionRepository(),
            fakeNutrition,
            settings,
        )
        val collectors = listOf(
            launch { subject.uiState.collect {} },
            launch { subject.events.collect { received += it } },
        )
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collectors.forEach { it.cancel() }
        }
    }

    private val state get() = viewModel.uiState.value as IngredientDetailUiState.Loaded
    private val section get() = state.nutrition!!

    private fun amount(nutrient: Nutrient) = section.view!!.rows.single { it.nutrient == nutrient }.amount

    private fun advance() = mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()

    // ---- Showing nutrition ------------------------------------------------------------------

    @Test
    fun `shows the linked food per typical serving first, with all twelve nutrients`() = test {
        assertEquals(LinkedFood(100, "Lentils, boiled"), section.food)
        assertTrue(section.perServing)
        assertTrue(section.hasServing)
        assertEquals(198.0, section.servingGrams!!, 0.0)
        assertEquals(Nutrient.entries.toList(), section.view!!.rows.map { it.nutrient })
        assertEquals(9.0 * 1.98, amount(Nutrient.PROTEIN)!!, 1e-9)
        assertNull(amount(Nutrient.CALORIES))
    }

    @Test
    fun `switches to per 100 g and back`() = test {
        viewModel.onNutritionBasisChange(perServing = false)
        assertFalse(section.perServing)
        assertEquals(9.0, amount(Nutrient.PROTEIN)!!, 1e-9)

        viewModel.onNutritionBasisChange(perServing = true)
        assertEquals(9.0 * 1.98, amount(Nutrient.PROTEIN)!!, 1e-9)
    }

    @Test
    fun `adds CNF's measure only when the serving is CNF's own`() {
        test { assertEquals("250 ml", section.servingMeasure) }
        // Rounded to the nearest gram, it's still CNF's serving.
        nutritionRepository.nutrition.value += lentils.id to
            cookedLentils.toNutrition(lentils.id, NutritionSource.SEED).copy(servingGrams = 198.4)
        test { assertEquals("250 ml", section.servingMeasure) }
        // The seed overrides the serving: CNF's 250 ml no longer describes it.
        nutritionRepository.nutrition.value += lentils.id to
            cookedLentils.toNutrition(lentils.id, NutritionSource.SEED).copy(servingGrams = 100.0)
        test {
            assertEquals(100.0, section.servingGrams!!, 0.0)
            assertNull(section.servingMeasure)
        }
    }

    @Test
    fun `a gram measure adds nothing`() {
        assertNull(cnfMeasure("50g"))
        assertNull(cnfMeasure(" 0.5 g "))
        assertNull(cnfMeasure(null))
        assertEquals("125 ml", cnfMeasure("125ml"))
        assertEquals("1 large", cnfMeasure("1 large"))
    }

    @Test
    fun `without a typical serving it shows per 100 g only and no badges`() {
        nutritionRepository.nutrition.value += lentils.id to
            cookedLentils.toNutrition(lentils.id).copy(servingGrams = null)
        test {
            assertFalse(section.hasServing)
            assertFalse(section.perServing)
            assertEquals(9.0, amount(Nutrient.PROTEIN)!!, 1e-9)
            assertEquals(emptyList<NutritionBadge>(), section.view!!.badges)
        }
    }

    @Test
    fun `badges are per typical serving and follow the protein threshold`() = test {
        // 198 g: 15.8 g fibre (over 15% DV), 17.8 g protein (under 20 g).
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE), section.view!!.badges)

        settings.settings.value = Settings(proteinThresholdGrams = 15)
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.HIGH_PROTEIN), section.view!!.badges)

        // Per 100 g shown: badges stay per serving.
        viewModel.onNutritionBasisChange(perServing = false)
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.HIGH_PROTEIN), section.view!!.badges)
    }

    @Test
    fun `seeded label values show as from a label, by the label's name`() {
        nutritionRepository.nutrition.value += lentils.id to cookedLentils.toNutrition(lentils.id, NutritionSource.SEED_LABEL)
            .copy(cnfFoodCode = null, cnfFoodName = "NOW Pea Protein, unflavoured")
        test {
            assertEquals(LinkedFood(null, "NOW Pea Protein, unflavoured", fromLabel = true), section.food)
            assertNotNull(section.view)
        }
    }

    @Test
    fun `the user's own values are not from a label`() = test(id = duckEgg.id) {
        assertFalse(section.food!!.fromLabel)
    }

    @Test
    fun `an ingredient without nutrition shows as unlinked`() {
        nutritionRepository.nutrition.value -= lentils.id
        test {
            assertNull(section.food)
            assertNull(section.view)
            assertNull(section.gramPrompt)
        }
    }

    // ---- Changing the link ------------------------------------------------------------------

    @Test
    fun `the picker searches as the user types and keeps the latest results`() = test {
        viewModel.onChangeLinkClick()
        assertEquals(CnfPickerView(), section.picker)

        viewModel.onCnfQueryChange("len")
        viewModel.onCnfQueryChange("lentils, r")
        advance()
        assertEquals("lentils, r", section.picker!!.query)
        assertEquals(listOf(redLentils), section.picker!!.results)
        // Debounced: the first query was never searched.
        assertEquals(listOf("lentils, r"), nutritionRepository.searches.filter { it.isNotBlank() })

        viewModel.onCnfQueryChange("zzz")
        advance()
        assertTrue(section.picker!!.noMatches)
    }

    @Test
    fun `opening the picker again starts with an empty search`() = test {
        viewModel.onChangeLinkClick()
        viewModel.onCnfQueryChange("lentils")
        advance()
        viewModel.onPickerDismissed()
        assertNull(section.picker)

        viewModel.onChangeLinkClick()
        assertEquals(CnfPickerView(), section.picker)
    }

    @Test
    fun `picking a food links it at once and closes the picker`() = test {
        viewModel.onChangeLinkClick()
        viewModel.onCnfPicked(redLentils)

        assertEquals(listOf(lentils.id to redLentils.foodCode), nutritionRepository.linked)
        assertNull(section.picker)
        assertEquals(LinkedFood(101, "Lentils, red, raw"), section.food)
        assertEquals(50.0, section.servingGrams!!, 0.0)
        assertFalse(state.isDirty)
    }

    @Test
    fun `picking the food already linked changes nothing`() = test {
        viewModel.onChangeLinkClick()
        viewModel.onCnfPicked(cookedLentils)
        assertEquals(emptyList<Pair<Long, Int>>(), nutritionRepository.linked)
    }

    @Test
    fun `Leave unlinked removes the link, or does nothing when there is none`() {
        test {
            viewModel.onChangeLinkClick()
            viewModel.onCnfPicked(null)
            assertEquals(listOf(lentils.id), nutritionRepository.unlinked)
            assertNull(section.food)
        }
        nutritionRepository.unlinked.clear()
        test {
            viewModel.onChangeLinkClick()
            viewModel.onCnfPicked(null)
            assertEquals(emptyList<Long>(), nutritionRepository.unlinked)
            assertNull(section.picker)
        }
    }

    @Test
    fun `Remove link unlinks at once`() = test {
        viewModel.onRemoveLink()
        assertEquals(listOf(lentils.id), nutritionRepository.unlinked)
        assertNull(section.food)
    }

    @Test
    fun `a failed link change says nothing changed`() = test {
        nutritionRepository.failure = SQLiteException("disk")
        viewModel.onRemoveLink()
        viewModel.onCnfPicked(redLentils)
        assertEquals(
            List(2) { DetailEvent.Message(DetailMessage.NutritionChangeFailed) },
            events,
        )
        assertFalse(section.isBusy)
        assertEquals(LinkedFood(100, "Lentils, boiled"), section.food)
    }

    @Test
    fun `a link the repository refuses says nothing changed`() = test {
        nutritionRepository.ingredientIds = emptySet()
        viewModel.onCnfPicked(redLentils)
        assertEquals(listOf(DetailEvent.Message(DetailMessage.NutritionChangeFailed)), events)
    }

    @Test
    fun `a seeded ingredient shows Edited once its link changes, and Reset brings the seeded link back`() = test {
        // The real repository marks the ingredient user-modified when it links; mirror that.
        viewModel.onCnfPicked(redLentils)
        repository.details.value += lentils.id to detail(lentils.copy(userModified = true))
        assertTrue(state.isEdited)
        assertTrue(state.canReset)

        repository.onReset = { id, _ ->
            repository.details.value += id to detail(lentils)
            nutritionRepository.nutrition.value += id to cookedLentils.toNutrition(id, NutritionSource.SEED)
            ResetIngredientResult.Reset
        }
        viewModel.onResetClick()
        viewModel.onResetConfirmed()

        assertFalse(state.isEdited)
        assertEquals(LinkedFood(100, "Lentils, boiled"), section.food)
    }

    // ---- Gram prompt ------------------------------------------------------------------------

    @Test
    fun `asks for a weight only for a linked each or ml ingredient with no gram conversion`() {
        test(id = duckEgg.id) { assertEquals(GramPrompt(BaseUnit.EACH, "egg"), section.gramPrompt) }
        // Syrup has a g unit, lentils are in grams.
        test(id = syrup.id) { assertNull(section.gramPrompt) }
        test(id = lentils.id) { assertNull(section.gramPrompt) }
    }

    @Test
    fun `saving the weight learns a g unit and keeps the form clean`() = test(id = duckEgg.id) {
        viewModel.onSaveGrams("70")
        settle()

        val learned = repository.learnedUnits.single()
        assertEquals(duckEgg.id, learned.ingredientId)
        assertEquals("g", learned.unit)
        assertEquals(1 / 70.0, learned.factor, 1e-12)
        assertNull(section.gramPrompt)
        assertEquals(listOf(UnitRow("g", 1 / 70.0, learned = false)), state.form.units)
        assertFalse(state.isDirty)
        assertEquals(listOf(DetailEvent.Message(DetailMessage.GramsSaved)), events)
    }

    @Test
    fun `a blank or zero weight is ignored`() = test(id = duckEgg.id) {
        viewModel.onSaveGrams("")
        viewModel.onSaveGrams("0")
        viewModel.onSaveGrams("abc")
        assertEquals(emptyList<Any>(), repository.learnedUnits)
        assertNotNull(section.gramPrompt)
    }

    @Test
    fun `a failed weight save says nothing changed`() = test(id = duckEgg.id) {
        repository.learnUnitFailure = SQLiteException("disk")
        viewModel.onSaveGrams("70")
        assertEquals(listOf(DetailEvent.Message(DetailMessage.NutritionChangeFailed)), events)
        assertEquals(emptyList<UnitRow>(), state.form.units)
    }

    private fun ingredient(
        id: Long,
        name: String,
        baseUnit: BaseUnit,
        eachUnitName: String? = null,
        seedKey: String? = null,
    ) = Ingredient(
        id = id,
        name = name,
        categoryId = produce.id,
        trackingMode = TrackingMode.EXACT,
        baseUnit = baseUnit,
        eachUnitName = eachUnitName,
        usualLocation = Location.PANTRY,
        pantryDays = 365,
        shelfLifeSource = ShelfLifeSource.SOUS_ESTIMATE,
        seedKey = seedKey,
    )

    private fun detail(ingredient: Ingredient, vararg units: IngredientUnit) =
        IngredientDetail(ingredient = ingredient, category = produce, aliases = emptyList(), units = units.toList())
}

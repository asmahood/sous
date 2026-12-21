package com.asmahood.sous.ui.plan

import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.toKitchenSettings
import com.asmahood.sous.data.plan.AddMealResult
import com.asmahood.sous.data.plan.AssignLeftoversResult
import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.data.plan.MoveMealResult
import com.asmahood.sous.data.plan.PlanChangeResult
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.PlanWindow
import com.asmahood.sous.data.plan.RemoveMealResult
import com.asmahood.sous.data.plan.SetSeasoningResult
import com.asmahood.sous.data.plan.SetSlotPortionsResult
import com.asmahood.sous.data.plan.SetSubstitutionResult
import com.asmahood.sous.data.plan.SkipResult
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.plan.SwapDishResult
import com.asmahood.sous.data.plan.planWindow
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.grocery.SubstituteCover
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.SlotPortions
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.model.SubstitutionPart
import com.asmahood.sous.engine.plan.FrozenDraw
import com.asmahood.sous.engine.plan.FrozenMadeAhead
import com.asmahood.sous.engine.plan.LeftoverFill
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.plan.Shortfall
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.substitution.SubstituteChoice
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

val TODAY: LocalDate = LocalDate.of(2026, 12, 8)

/** A plan window whose weeks start on [TODAY] (a Tuesday): this week is TODAY to +6, next week +7 to +13. */
val WINDOW: PlanWindow = planWindow(TODAY, TODAY.dayOfWeek)
private val NOW: Instant = TODAY.atTime(9, 0).toInstant(ZoneOffset.UTC)

/** Dinner: 2 portions at 18:00; lunch: 1 portion. */
val PLAN_SETTINGS = Settings(dinnerPortions = 2, lunchPortions = 1)

/** A plan: meals with their dishes and slots, read both as entries and as a kitchen snapshot. */
class PlanFixture {
    val meals = mutableListOf<Meal>()
    val dishes = mutableListOf<MealDish>()
    val slots = mutableListOf<PlanSlot>()

    fun meal(id: Long, vararg names: String, portions: Int = 4, status: MealStatus = MealStatus.PLANNED, cookedAt: Instant? = null, mainRecipeId: Long? = null, leftoverPortions: Int? = null, sideRecipeIds: List<Long?> = emptyList()) {
        meals += Meal(id = id, status = status, portions = portions, leftoverPortions = leftoverPortions, cookedAt = cookedAt, createdAt = NOW)
        names.forEachIndexed { i, name ->
            dishes += MealDish(
                id = id * 10 + i,
                mealId = id,
                recipeId = if (i == 0) mainRecipeId else sideRecipeIds.getOrNull(i - 1),
                recipeName = name,
                role = if (i == 0) DishRole.MAIN else DishRole.SIDE,
            )
        }
    }

    /** Adds rub or marinade [recipeId] to meal [mealId] as its SEASONING dish. */
    /** A SEASONING dish of [mealId]; [forDishId] is the side it goes with (null: the main). */
    fun seasoning(mealId: Long, recipeId: Long, name: String, forDishId: Long? = null, id: Long = mealId * 10 + 9) {
        dishes += MealDish(id = id, mealId = mealId, recipeId = recipeId, recipeName = name, role = DishRole.SEASONING, forDishId = forDishId)
    }

    fun cook(mealId: Long, days: Long, type: MealType, portions: Int? = null) {
        slots += PlanSlot(TODAY.plusDays(days), type, SlotKind.COOK, mealId, portions)
    }

    fun leftovers(mealId: Long, days: Long, type: MealType, portions: Int? = null) {
        slots += PlanSlot(TODAY.plusDays(days), type, SlotKind.LEFTOVERS, mealId, portions)
    }

    fun skip(days: Long, type: MealType) {
        slots += PlanSlot(TODAY.plusDays(days), type, SlotKind.SKIP)
    }

    fun entries(): List<PlanEntry> = slots
        .sortedWith(compareBy({ it.date }, { it.mealType.ordinal }))
        .map { slot -> PlanEntry(slot, meals.firstOrNull { it.id == slot.mealId }, dishes.filter { it.mealId == slot.mealId }) }

    fun kitchen(
        recipes: List<Recipe> = emptyList(),
        ingredients: List<Ingredient> = emptyList(),
        frozenDraws: List<FrozenDraw> = emptyList(),
        frozenMadeAhead: List<FrozenMadeAhead> = emptyList(),
        shortfalls: List<Shortfall> = emptyList(),
        inventory: List<InventoryItem> = emptyList(),
        recipeIngredients: List<RecipeIngredient> = emptyList(),
        covers: List<SubstituteCover> = emptyList(),
        buyOriginal: Set<BuyOriginal> = emptySet(),
        slotPortions: List<SlotPortions> = emptyList(),
        recipeCuisines: List<RecipeCuisine> = emptyList(),
        substitutions: List<Substitution> = emptyList(),
        substitutionParts: List<SubstitutionPart> = emptyList(),
        simulate: Boolean = false,
    ): KitchenState {
        val snapshot = KitchenSnapshot(
            now = NOW,
            zone = ZoneOffset.UTC,
            settings = PLAN_SETTINGS.toKitchenSettings(),
            ingredients = ingredients,
            ingredientUnits = emptyList(),
            inventory = inventory,
            recipes = recipes,
            recipeIngredients = recipeIngredients,
            recipeCuisines = recipeCuisines,
            meals = meals.toList(),
            mealDishes = dishes.toList(),
            planSlots = slots.toList(),
            slotPortionOverrides = slotPortions,
            substitutions = substitutions,
            substitutionParts = substitutionParts,
        )
        // The real plan simulation of the snapshot, or the given one.
        val simulation = if (simulate) {
            PlanSimulator.simulate(snapshot, buyOriginal)
        } else {
            PlanSimulation(emptyList(), shortfalls, frozenDraws, emptyMap(), covers = covers, frozenMadeAhead = frozenMadeAhead)
        }
        return KitchenState(
            snapshot = snapshot,
            simulation = simulation,
            portions = PLAN_SETTINGS.dinnerPortions,
            suggestions = emptyList(),
            matches = recipes.associate { it.id to Matcher.match(snapshot, simulation, it.id, PLAN_SETTINGS.dinnerPortions)!! },
            buyOriginal = buyOriginal,
        )
    }
}

fun ref(days: Long, type: MealType) = SlotRef(TODAY.plusDays(days), type)

/**
 * A [PlanRepository] whose plan the test sets; records each range observed, and each plan change
 * as a call (name and arguments) answered with the result the test scripts.
 */
class FakePlanRepository : PlanRepository {
    val entries = MutableStateFlow<List<PlanEntry>>(emptyList())
    val ranges = mutableListOf<Pair<LocalDate, LocalDate>>()
    val calls = mutableListOf<List<Any>>()

    var skipResult: SkipResult = SkipResult.Skipped
    var clearSkipResult = true
    var portionsResult: PlanChangeResult = PlanChangeResult.Changed()
    var removeResult: RemoveMealResult = RemoveMealResult.Removed(emptyList())
    var swapResult: SwapDishResult = SwapDishResult.Swapped()
    var moveResult: MoveMealResult = MoveMealResult.Moved(emptyList())
    var unassignResult = true
    var setSubstitutionResult: SetSubstitutionResult = SetSubstitutionResult.Set
    var setSeasoningResult: SetSeasoningResult = SetSeasoningResult.Set()
    var setSlotPortionsResult: SetSlotPortionsResult = SetSlotPortionsResult.Set()
    var defaultPortions: (MealType, Long) -> Int? = { _, _ -> null }
    var addResult: AddMealResult = AddMealResult.Added(1, 4)
    var fill: LeftoverFill? = LeftoverFill(emptyList(), 0)
    var assignResult: (List<LeftoverAssignment>) -> AssignLeftoversResult = { AssignLeftoversResult.Assigned(emptyList()) }
    var leftoverOptions: (SlotRef) -> List<LeftoverOption> = { emptyList() }

    /** Plan changes, by name, that throw as a failed write would; still recorded as calls. */
    var failing: Set<String> = emptySet()

    private fun <T> call(name: String, vararg args: Any, result: () -> T): T {
        calls += listOf(name, *args)
        if (name in failing) throw SQLiteException("$name failed")
        return result()
    }

    override fun observeSlots(from: LocalDate, to: LocalDate): Flow<List<PlanEntry>> {
        ranges += from to to
        return entries.map { list -> list.filter { !it.slot.date.isBefore(from) && !it.slot.date.isAfter(to) } }
    }

    override suspend fun defaultPortions(mealType: MealType, mainRecipeId: Long): Int? = defaultPortions.invoke(mealType, mainRecipeId)
    override suspend fun addMeal(slot: SlotRef, mainRecipeId: Long, sideRecipeIds: List<Long>, portions: Int?): AddMealResult =
        call("addMeal", slot, mainRecipeId, sideRecipeIds, portions ?: "default") { addResult }
    override suspend fun skip(slot: SlotRef): SkipResult = call("skip", slot) { skipResult }
    override suspend fun clearSkip(slot: SlotRef): Boolean = call("clearSkip", slot) { clearSkipResult }
    override suspend fun setPortions(mealId: Long, portions: Int): PlanChangeResult = call("setPortions", mealId, portions) { portionsResult }
    override suspend fun removeMeal(mealId: Long): RemoveMealResult = call("removeMeal", mealId) { removeResult }
    override suspend fun skipMeal(mealId: Long): RemoveMealResult = call("skipMeal", mealId) { removeResult }
    override suspend fun swapDish(mealId: Long, dishId: Long, recipeId: Long): SwapDishResult =
        call("swapDish", mealId, dishId, recipeId) { swapResult }
    override suspend fun moveMeal(mealId: Long, to: SlotRef): MoveMealResult = call("moveMeal", mealId, to) { moveResult }
    override suspend fun setSubstitution(mealId: Long, recipeIngredientId: Long, choice: SubstituteChoice): SetSubstitutionResult =
        call("setSubstitution", mealId, recipeIngredientId, choice) { setSubstitutionResult }
    override suspend fun setSeasoning(mealId: Long, recipeId: Long?, forDishId: Long?): SetSeasoningResult =
        call("setSeasoning", mealId, recipeId ?: "none", *listOfNotNull(forDishId?.let { "for $it" }).toTypedArray()) { setSeasoningResult }
    override suspend fun setSlotPortions(slot: SlotRef, portions: Int?): SetSlotPortionsResult =
        call("setSlotPortions", slot, portions ?: "default") { setSlotPortionsResult }
    override suspend fun suggestLeftoverFill(mealId: Long): LeftoverFill? = fill
    override suspend fun assignLeftovers(mealId: Long, slots: List<LeftoverAssignment>): AssignLeftoversResult =
        call("assignLeftovers", mealId, slots) { assignResult(slots) }
    override suspend fun unassignLeftovers(slot: SlotRef): Boolean = call("unassignLeftovers", slot) { unassignResult }
    override suspend fun leftoverOptions(slot: SlotRef): List<LeftoverOption> = leftoverOptions.invoke(slot)
    /** What [uncoveredLeftoverSlots] returns, asked afresh on each call. */
    var uncovered: () -> List<PlanSlot> = { emptyList() }
    override suspend fun uncoveredLeftoverSlots(from: LocalDate): List<PlanSlot> = call("uncoveredLeftoverSlots", from) { uncovered() }
}

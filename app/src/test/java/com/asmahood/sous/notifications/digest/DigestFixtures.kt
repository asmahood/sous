package com.asmahood.sous.notifications.digest

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.kitchenState
import com.asmahood.sous.ui.today.recipe
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.yield

/** The fixture kitchen's day (`kitchenState()` is at 2026-12-02 12:00 UTC). */
val DIGEST_TODAY: LocalDate = LocalDate.of(2026, 12, 2)

/** A kitchen with nothing to report. */
fun emptyDigestKitchen(): KitchenState = kitchenState(emptyList())

/** A kitchen whose digest has tonight's "Tray bake chicken with Rice" and Spinach to use soon. */
fun digestKitchen(): KitchenState {
    val base = kitchenState(emptyList())
    val now = base.snapshot.now
    return base.copy(
        snapshot = base.snapshot.copy(
            ingredients = listOf(ingredient(10, "Spinach")),
            inventory = listOf(
                InventoryItem(
                    id = 5,
                    kind = InventoryKind.INGREDIENT,
                    ingredientId = 10,
                    location = Location.FRIDGE,
                    amount = 100.0,
                    useBy = DIGEST_TODAY.plusDays(1),
                    addedAt = now,
                ),
            ),
            meals = listOf(Meal(id = 1, status = MealStatus.PLANNED, portions = 2, createdAt = now)),
            mealDishes = listOf(
                MealDish(id = 1, mealId = 1, recipeId = 1, recipeName = "Tray bake chicken", role = DishRole.MAIN),
                MealDish(id = 2, mealId = 1, recipeId = 2, recipeName = "Rice", role = DishRole.SIDE),
            ),
            planSlots = listOf(PlanSlot(DIGEST_TODAY, MealType.DINNER, SlotKind.COOK, mealId = 1)),
        ),
    )
}

/**
 * A kitchen whose digest has only a marinade: "Teriyaki marinade" (recipe 8) for tomorrow's dinner
 * of "Salmon" (meal 7), which marinates at least [minHours] h, at most [maxHours] (#387: the dish's time). Dinner is at 6 pm, so 21 h
 * starts it tonight at 9 pm.
 */
fun marinadeDigestKitchen(minHours: Double = 21.0, maxHours: Double? = null): KitchenState {
    val base = kitchenState(emptyList())
    val now = base.snapshot.now
    return base.copy(
        snapshot = base.snapshot.copy(
            recipes = listOf(
                recipe(6, "Salmon").copy(seasoning = Seasoning.MARINATED, marinateMinHours = minHours, marinateMaxHours = maxHours),
                recipe(8, "Teriyaki marinade", type = RecipeType.MARINADE),
            ),
            meals = listOf(Meal(id = 7, status = MealStatus.PLANNED, portions = 2, createdAt = now)),
            mealDishes = listOf(
                MealDish(id = 70, mealId = 7, recipeId = 6, recipeName = "Salmon", role = DishRole.MAIN),
                MealDish(id = 71, mealId = 7, recipeId = 8, recipeName = "Teriyaki marinade", role = DishRole.SEASONING),
            ),
            planSlots = listOf(PlanSlot(DIGEST_TODAY.plusDays(1), MealType.DINNER, SlotKind.COOK, mealId = 7)),
        ),
    )
}

/** A kitchen whose only digest item is tonight's meal of a seasoning alone, which no line names. */
fun seasoningOnlyDigestKitchen(): KitchenState {
    val base = kitchenState(emptyList())
    return base.copy(
        snapshot = base.snapshot.copy(
            meals = listOf(Meal(id = 1, status = MealStatus.PLANNED, portions = 2, createdAt = base.snapshot.now)),
            mealDishes = listOf(MealDish(id = 1, mealId = 1, recipeId = null, recipeName = "Cajun rub", role = DishRole.SEASONING)),
            planSlots = listOf(PlanSlot(DIGEST_TODAY, MealType.DINNER, SlotKind.COOK, mealId = 1)),
        ),
    )
}

/** A [DigestStateStore] in memory. */
class FakeDigestStateStore(initial: DigestState = DigestState()) : DigestStateStore {
    override val state = MutableStateFlow(initial)

    override suspend fun setPromptAnswered() {
        state.value = state.value.copy(promptAnswered = true)
    }

    override suspend fun setLastRunDate(date: LocalDate) {
        state.value = state.value.copy(lastRunDate = date)
    }

    override suspend fun setCardDismissedDate(date: LocalDate) {
        state.value = state.value.copy(cardDismissedDate = date)
    }
}

/** [DigestNotifications] that records what it posts; [allowed] is whether it can. */
class FakeDigestNotifications(var allowed: Boolean = true) : DigestNotifications {
    val posted = mutableListOf<List<DigestLine>>()

    override fun canPost(): Boolean = allowed

    override fun post(lines: List<DigestLine>) {
        if (allowed) posted += lines
    }
}

/** A [DigestScheduler] that counts reschedules; like the real one, it can't reschedule once cancelled. */
class FakeDigestScheduler : DigestScheduler {
    var reschedules = 0

    override fun start() = Unit

    override suspend fun reschedule() {
        yield()
        reschedules++
    }

    override fun canScheduleExact(): Boolean = false
}

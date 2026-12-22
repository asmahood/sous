package com.asmahood.sous.engine.digest

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/**
 * Works out what the daily digest says (#52 AC1-AC5, #15 AC4) from the kitchen at digest time.
 *
 * - **Tonight**: today's dinner slot, when it's a planned meal still to cook or leftovers not yet
 *   eaten. A skipped slot, a cooked meal or eaten leftovers is nothing.
 * - **Use soon**: the Use soon card's use-soon items: everything in stock, in any location, whose
 *   use-by is in the use-soon window ([UseByStatus.USE_SOON]); past use-by items are not included.
 *   Ordered by use-by, then name, then location, then id.
 * - **Thaw**: what tomorrow's planned meals can only get from the freezer. For a cooked meal, the
 *   freezer batches the plan reserves for it ([PlanSimulator] draws on the freezer only once the
 *   unfrozen stock runs out). For a leftovers slot, the frozen leftovers of its meal it needs once
 *   the unfrozen ones are used, with today's leftovers slots served first. And a rub or marinade's
 *   made-ahead batch the meal uses from the freezer ([PlanSimulation.frozenMadeAhead], #253).
 *
 * Deterministic: everything comes from the snapshot, in a fixed order.
 */
object DigestBuilder {

    /** Amounts this small are floating-point dust, not portions to move. */
    private const val EPSILON = 1e-9

    /**
     * The digest at [kitchen]'s time, or null when there's nothing to report. [simulation] must
     * come from [kitchen].
     */
    fun build(kitchen: KitchenSnapshot, simulation: PlanSimulation = PlanSimulator.simulate(kitchen)): Digest? {
        val tonight = tonight(kitchen)
        val useSoon = useSoon(kitchen)
        val thaw = thaw(kitchen, simulation)
        val marinades = marinades(kitchen)
        if (tonight == null && useSoon.isEmpty() && thaw.isEmpty() && marinades.isEmpty()) return null
        return Digest(date = kitchen.today, tonight = tonight, useSoon = useSoon, thaw = thaw, marinades = marinades)
    }

    // ---- Tonight ----

    private fun tonight(kitchen: KitchenSnapshot): DigestMeal? {
        val slot = kitchen.planSlots.firstOrNull { it.date == kitchen.today && it.mealType == MealType.DINNER }
            ?: return null
        val mealId = slot.mealId ?: return null
        val meal = kitchen.meals.firstOrNull { it.id == mealId } ?: return null
        val upcoming = when (slot.kind) {
            SlotKind.COOK -> meal.status == MealStatus.PLANNED
            SlotKind.LEFTOVERS -> slot.consumedAt == null
            SlotKind.SKIP -> false
        }
        return if (upcoming) digestMeal(kitchen, slot, mealId) else null
    }

    // ---- Use soon ----

    private val USE_SOON_ORDER = compareBy<DigestUseSoonItem> { it.useBy }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        .thenBy { it.location }
        .thenBy { it.itemId }

    private fun useSoon(kitchen: KitchenSnapshot): List<DigestUseSoonItem> =
        kitchen.inventory
            .filter { kitchen.counts(it) && inStock(it) && kitchen.useByStatus(it) == UseByStatus.USE_SOON }
            .mapNotNull { item ->
                val name = if (item.kind == InventoryKind.INGREDIENT) {
                    kitchen.ingredient(item.ingredientId!!)?.name ?: return@mapNotNull null
                } else {
                    item.name!!
                }
                DigestUseSoonItem(
                    itemId = item.id,
                    kind = item.kind,
                    ingredientId = item.ingredientId,
                    mealId = item.mealId,
                    name = name,
                    location = item.location,
                    useBy = item.useBy!!,
                )
            }
            .sortedWith(USE_SOON_ORDER)

    /** As the kitchen lists it: exact amounts and leftovers above zero, level items not out. */
    private fun inStock(item: InventoryItem): Boolean =
        item.amount?.let { it > EPSILON } ?: (item.level != Level.OUT)

    // ---- Thaw ----

    private fun thaw(kitchen: KitchenSnapshot, simulation: PlanSimulation): List<DigestThaw> {
        val tomorrow = kitchen.today.plusDays(1)
        val thaws = ingredientThaws(kitchen, simulation, tomorrow) + preparedThaws(kitchen, simulation, tomorrow) +
            leftoverThaws(kitchen, tomorrow)
        // Stable: within a slot, keeps reservation or allocation order.
        return thaws.sortedWith(compareBy({ it.forMeal.mealType.ordinal }, { it.forMeal.mealId }))
    }

    private fun ingredientThaws(kitchen: KitchenSnapshot, simulation: PlanSimulation, tomorrow: LocalDate): List<DigestThaw> {
        val itemsById = kitchen.inventory.associateBy { it.id }
        return kitchen.plannedCookMeals(from = tomorrow)
            .filter { it.slot.date == tomorrow }
            .flatMap { planned ->
                val forMeal = digestMeal(kitchen, planned.slot, planned.meal.id)
                simulation.reservationsFor(planned.meal.id).mapNotNull { reservation ->
                    val batch = itemsById[reservation.batchId]
                    if (batch?.location != Location.FREEZER) return@mapNotNull null
                    val ingredient = kitchen.ingredient(reservation.ingredientId) ?: return@mapNotNull null
                    DigestThaw.Ingredient(
                        itemId = batch.id,
                        name = ingredient.name,
                        forMeal = forMeal,
                        ingredientId = ingredient.id,
                        amount = reservation.amount,
                        baseUnit = ingredient.baseUnit,
                    )
                }
            }
    }

    private fun preparedThaws(kitchen: KitchenSnapshot, simulation: PlanSimulation, tomorrow: LocalDate): List<DigestThaw> {
        val itemsById = kitchen.inventory.associateBy { it.id }
        return kitchen.plannedCookMeals(from = tomorrow)
            .filter { it.slot.date == tomorrow }
            .flatMap { planned ->
                val forMeal = digestMeal(kitchen, planned.slot, planned.meal.id)
                simulation.frozenMadeAheadOf(planned.meal.id).mapNotNull { use ->
                    val batch = itemsById[use.batchId] ?: return@mapNotNull null
                    DigestThaw.Prepared(itemId = batch.id, name = batch.name!!, forMeal = forMeal, recipeId = use.recipeId)
                }
            }
    }

    /**
     * Frozen leftovers tomorrow's leftovers slots need. Uneaten leftovers slots from today through
     * tomorrow take portions of their meal's leftovers still good on the slot's day in slot order:
     * unfrozen before frozen, then by use-by and id. What tomorrow's slots take from the freezer is
     * the thaw, per item and slot.
     */
    private fun leftoverThaws(kitchen: KitchenSnapshot, tomorrow: LocalDate): List<DigestThaw> {
        val slots = kitchen.planSlots
            .filter { slot ->
                slot.kind == SlotKind.LEFTOVERS && slot.mealId != null && slot.consumedAt == null &&
                    !slot.date.isBefore(kitchen.today) && !slot.date.isAfter(tomorrow)
            }
            .sortedWith(compareBy({ it.date }, { it.mealType.ordinal }))
        val remaining = mutableMapOf<Long, Double>()
        val thaws = mutableListOf<DigestThaw>()
        for (slot in slots) {
            val mealId = slot.mealId!!
            var left = kitchen.portionsFor(slot.date, slot.mealType).toDouble()
            val drawn = linkedMapOf<InventoryItem, Double>()
            for (item in leftoversOf(kitchen, mealId, slot.date)) {
                if (left <= EPSILON) break
                val have = remaining.getOrPut(item.id) { item.amount!! }
                if (have <= EPSILON) continue
                val take = minOf(have, left)
                remaining[item.id] = have - take
                left -= take
                if (item.location == Location.FREEZER) drawn.merge(item, take, Double::plus)
            }
            if (slot.date != tomorrow || drawn.isEmpty()) continue
            val forMeal = digestMeal(kitchen, slot, mealId)
            drawn.forEach { (item, portions) ->
                thaws += DigestThaw.Leftover(
                    itemId = item.id,
                    name = item.name!!,
                    forMeal = forMeal,
                    sourceMealId = item.mealId,
                    portions = portions,
                )
            }
        }
        return thaws
    }

    /** The meal's leftovers still good on [date], in the order they're eaten. */
    private fun leftoversOf(kitchen: KitchenSnapshot, mealId: Long, date: LocalDate): List<InventoryItem> =
        kitchen.leftovers
            .filter { it.mealId == mealId && it.useBy?.isBefore(date) != true }
            .sortedWith(compareBy<InventoryItem>({ it.location == Location.FREEZER }, { it.useBy ?: LocalDate.MAX }, { it.id }))

    // ---- Marinades ----

    private fun marinades(kitchen: KitchenSnapshot): List<DigestMarinade> {
        val nextDigest = kitchen.now.atZone(kitchen.zone).plusDays(1).toInstant()
        return kitchen.plannedCookMeals().mapNotNull { planned ->
            val timing = MarinadeTiming.forMeal(kitchen, planned.meal.id) ?: return@mapNotNull null
            val start = timing.startAt.toInstant()
            if (!timing.mealAt.toInstant().isAfter(kitchen.now) || !start.isBefore(nextDigest)) return@mapNotNull null
            val dish = planned.dishes.first { it.role == DishRole.SEASONING && it.recipeId == timing.marinadeId }
            DigestMarinade(
                forMeal = digestMeal(kitchen, planned.slot, planned.meal.id),
                recipeId = timing.marinadeId,
                name = dish.recipeName,
                startAt = timing.startAt.toLocalDateTime(),
                marinateMinHours = timing.marinateMinHours,
                marinateMaxHours = timing.marinateMaxHours,
                late = timing.tooLate(kitchen.now),
            )
        }.sortedWith(compareBy({ it.startAt }, { it.forMeal.mealType.ordinal }, { it.forMeal.mealId }))
    }

    private fun digestMeal(kitchen: KitchenSnapshot, slot: PlanSlot, mealId: Long): DigestMeal = DigestMeal(
        date = slot.date,
        mealType = slot.mealType,
        kind = slot.kind,
        mealId = mealId,
        dishes = kitchen.dishesOf(mealId),
    )
}

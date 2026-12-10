package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.grocery.SubstituteCover
import com.asmahood.sous.engine.model.MealType
import java.time.LocalDate

/*
 * The result of [PlanSimulator.simulate]. Amounts are in the ingredient's base
 * unit. Lists follow cooking order (date, lunch before dinner, meal id), so the
 * same snapshot always gives the same result.
 */

/** [amount] of batch [batchId] set aside for planned meal [mealId], cooked on [date]. */
data class Reservation(
    val batchId: Long,
    val ingredientId: Long,
    val mealId: Long,
    val date: LocalDate,
    val mealType: MealType,
    val amount: Double,
)

/** The planned meal [mealId] needs [needed] of the ingredient but [missing] of it has no stock. */
data class Shortfall(
    val mealId: Long,
    val ingredientId: Long,
    val needed: Double,
    val missing: Double,
)

/**
 * The planned meal [mealId] draws [amount] of the ingredient from the freezer,
 * because the unfrozen stock isn't enough: it has to be thawed first.
 */
data class FrozenDraw(
    val mealId: Long,
    val ingredientId: Long,
    val amount: Double,
)

/**
 * The planned meal [mealId] uses made-ahead batch [batchId] of rub or marinade [recipeId] instead
 * of its spices ([com.asmahood.sous.engine.match.MadeAhead]), and the batch is in the freezer: it
 * has to be thawed first.
 */
data class FrozenMadeAhead(
    val mealId: Long,
    val batchId: Long,
    val recipeId: Long,
)

/** Unreserved, unexpired stock of an ingredient today; [frozenAmount] of [amount] is in the freezer. */
data class Availability(
    val amount: Double,
    val frozenAmount: Double,
) {
    val unfrozenAmount: Double get() = amount - frozenAmount

    companion object {
        val NONE = Availability(amount = 0.0, frozenAmount = 0.0)
    }
}

/** What the planned meals claim from inventory, and what's left for cooking now. */
data class PlanSimulation(
    val reservations: List<Reservation>,
    val shortfalls: List<Shortfall>,
    val frozenDraws: List<FrozenDraw>,
    /** By ingredient id; only ingredients with exact stock that isn't expired today. */
    val available: Map<Long, Availability>,
    /** Planned meals' needs covered by an in-stock substitute, in cooking order (#30). */
    val covers: List<SubstituteCover> = emptyList(),
    /** Planned meals' frozen made-ahead batches, in cooking order (#253). */
    val frozenMadeAhead: List<FrozenMadeAhead> = emptyList(),
) {
    private val reservationsByBatch by lazy { reservations.groupBy { it.batchId } }
    private val reservationsByMeal by lazy { reservations.groupBy { it.mealId } }
    private val shortfallsByMeal by lazy { shortfalls.groupBy { it.mealId } }
    private val frozenDrawsByMeal by lazy { frozenDraws.groupBy { it.mealId } }
    private val coversByMeal by lazy { covers.groupBy { it.mealId } }
    private val frozenMadeAheadByMeal by lazy { frozenMadeAhead.groupBy { it.mealId } }

    /** The batch's reservations in cooking order ("300 g reserved for Thu"). */
    fun reservationsOf(batchId: Long): List<Reservation> = reservationsByBatch[batchId].orEmpty()

    /** Everything the planned meal has reserved. */
    fun reservationsFor(mealId: Long): List<Reservation> = reservationsByMeal[mealId].orEmpty()

    fun shortfallsOf(mealId: Long): List<Shortfall> = shortfallsByMeal[mealId].orEmpty()

    fun frozenDrawsOf(mealId: Long): List<FrozenDraw> = frozenDrawsByMeal[mealId].orEmpty()

    /** The made-ahead batches the planned meal uses from the freezer, in dish order. */
    fun frozenMadeAheadOf(mealId: Long): List<FrozenMadeAhead> = frozenMadeAheadByMeal[mealId].orEmpty()

    /** The planned meal's needs covered by a substitute, in line order. */
    fun coversOf(mealId: Long): List<SubstituteCover> = coversByMeal[mealId].orEmpty()

    /** Unreserved stock of the ingredient today; [Availability.NONE] if there is none. */
    fun availableNow(ingredientId: Long): Availability = available[ingredientId] ?: Availability.NONE
}

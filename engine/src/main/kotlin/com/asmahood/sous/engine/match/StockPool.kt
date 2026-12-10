package com.asmahood.sous.engine.match

import com.asmahood.sous.engine.plan.Availability
import com.asmahood.sous.engine.plan.PlanSimulation

/** An ingredient's unreserved stock still free while one recipe is matched. */
internal class StockPool(var unfrozen: Double, var frozen: Double) {
    val total: Double get() = unfrozen + frozen

    /** Takes up to [amount], unfrozen first. */
    fun take(amount: Double): Taken {
        val fromUnfrozen = minOf(unfrozen, amount).coerceAtLeast(0.0)
        val fromFrozen = minOf(frozen, amount - fromUnfrozen).coerceAtLeast(0.0)
        unfrozen -= fromUnfrozen
        frozen -= fromFrozen
        return Taken(fromUnfrozen, fromFrozen)
    }

    /** Puts back what [take] took. */
    fun release(taken: Taken) {
        unfrozen += taken.unfrozen
        frozen += taken.frozen
    }

    /** What one [take] took, split by whether it came from the freezer. */
    data class Taken(val unfrozen: Double, val frozen: Double) {
        companion object {
            val NOTHING = Taken(0.0, 0.0)
        }
    }

    companion object {
        /** The unreserved stock of the ingredient, plus [own] (what the meal matched for reserved). */
        fun of(simulation: PlanSimulation, ingredientId: Long, own: Availability?): StockPool {
            val available = simulation.availableNow(ingredientId)
            val extra = own ?: Availability.NONE
            return StockPool(
                unfrozen = available.unfrozenAmount + extra.unfrozenAmount,
                frozen = available.frozenAmount + extra.frozenAmount,
            )
        }
    }
}

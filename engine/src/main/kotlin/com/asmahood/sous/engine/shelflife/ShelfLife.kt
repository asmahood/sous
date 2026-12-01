package com.asmahood.sous.engine.shelflife

import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import java.time.LocalDate

/** An estimated use-by for an ingredient at a location. */
sealed interface UseByEstimate {

    /** Use by [date]. */
    data class UseBy(val date: LocalDate) : UseByEstimate

    /** No use-by (salt, sugar): never "use soon". */
    data object NeverExpires : UseByEstimate

    /**
     * The ingredient has no shelf life for [location], so it isn't usually
     * stored there. The user can continue and enter a use-by themselves.
     */
    data class NotUsuallyStoredHere(val location: Location) : UseByEstimate
}

/** What opening an item changes. */
sealed interface OpenedEstimate {

    /** Opening doesn't affect this ingredient: keep its use-by and location. */
    data object Unaffected : OpenedEstimate

    /**
     * Once opened, use by [useBy]. [moveTo] is where it should now be kept,
     * or null if it is already there.
     */
    data class Opened(val useBy: LocalDate, val moveTo: Location?) : OpenedEstimate
}

/**
 * Estimates use-by dates from an ingredient's shelf life. Pure: callers pass
 * the current date in.
 */
object ShelfLife {

    /** Use-by for stock added at [location] on [addedOn]: [addedOn] + shelf life there. */
    fun onAdd(ingredient: Ingredient, location: Location, addedOn: LocalDate): UseByEstimate =
        estimate(ingredient, location, addedOn)

    /**
     * Use-by after moving an item to [to] on [today] (freezing, thawing):
     * [today] + shelf life at the new location.
     */
    fun onMove(ingredient: Ingredient, to: Location, today: LocalDate): UseByEstimate =
        estimate(ingredient, to, today)

    /**
     * Use-by after opening an item kept at [location] on [today]: [today] +
     * opened days, but never later than [currentUseBy]. Unaffected when the
     * ingredient has no opened shelf life or never expires.
     */
    fun onOpen(
        ingredient: Ingredient,
        location: Location,
        today: LocalDate,
        currentUseBy: LocalDate? = null,
    ): OpenedEstimate {
        val openedDays = ingredient.openedDays
        if (openedDays == null || ingredient.neverExpires) return OpenedEstimate.Unaffected
        val openedUseBy = today.plusDays(openedDays.toLong())
        val useBy = if (currentUseBy != null && currentUseBy < openedUseBy) currentUseBy else openedUseBy
        val moveTo = ingredient.openedLocation?.takeIf { it != location }
        return OpenedEstimate.Opened(useBy, moveTo)
    }

    private fun estimate(ingredient: Ingredient, location: Location, from: LocalDate): UseByEstimate {
        if (ingredient.neverExpires) return UseByEstimate.NeverExpires
        val days = ingredient.shelfLifeDays(location) ?: return UseByEstimate.NotUsuallyStoredHere(location)
        return UseByEstimate.UseBy(from.plusDays(days.toLong()))
    }
}

package com.asmahood.sous.notifications.digest

import android.content.res.Resources
import com.asmahood.sous.R
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.digest.Digest
import com.asmahood.sous.engine.digest.DigestBuilder
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.SlotKind

/**
 * A line of the digest as the notification and the Today card say it, in the digest's order:
 * tonight first (#52 AC5), then use soon (AC2), then thaw (AC4).
 */
sealed interface DigestLine {
    /** Tonight's dinner: its [dishes], main first; [leftovers] when it's a leftovers night. */
    data class Tonight(val dishes: List<String>, val leftovers: Boolean) : DigestLine

    /** The first few distinct [names] to use soon, and how many [more] there are. */
    data class UseSoon(val names: List<String>, val more: Int) : DigestLine

    /** What to move from the freezer to the fridge for tomorrow, distinct [names] in meal order. */
    data class Thaw(val names: List<String>) : DigestLine
}

/** How many use-soon names a line shows, like the Use soon card. */
internal const val DIGEST_NAMES_SHOWN = 3

/** This digest's lines, in order; a section with nothing to say has no line. */
fun Digest.lines(): List<DigestLine> = buildList {
    tonight?.let { meal ->
        val dishes = meal.dishes.filter { it.role != DishRole.SEASONING }.map { it.recipeName }
        if (dishes.isNotEmpty()) add(DigestLine.Tonight(dishes, leftovers = meal.kind == SlotKind.LEFTOVERS))
    }
    val useSoonNames = useSoon.map { it.name }.distinctBy { it.lowercase() }
    if (useSoonNames.isNotEmpty()) {
        add(DigestLine.UseSoon(useSoonNames.take(DIGEST_NAMES_SHOWN), (useSoonNames.size - DIGEST_NAMES_SHOWN).coerceAtLeast(0)))
    }
    val thawNames = thaw.map { it.name }.distinctBy { it.lowercase() }
    if (thawNames.isNotEmpty()) add(DigestLine.Thaw(thawNames))
}

/** The line in words: "Tonight: Chili with rice", "Use soon: spinach, chicken, +2", "Thaw for tomorrow: salmon". */
fun DigestLine.text(resources: Resources): String = when (this) {
    is DigestLine.Tonight -> {
        val meal = dishesText(resources, dishes)
        resources.getString(if (leftovers) R.string.digest_line_tonight_leftovers else R.string.digest_line_tonight, meal)
    }
    is DigestLine.UseSoon -> {
        val list = names.joinToString(", ")
        val named = if (more > 0) resources.getString(R.string.digest_names_more, list, more) else list
        resources.getString(R.string.digest_line_use_soon, named)
    }
    is DigestLine.Thaw -> resources.getString(R.string.digest_line_thaw, names.joinToString(", "))
}

/** "Chili", "Chili with rice", "Chili with rice and slaw", as the Tonight card names a meal. */
internal fun dishesText(resources: Resources, dishes: List<String>): String = when (dishes.size) {
    1 -> dishes.single()
    else -> {
        val sides = dishes.drop(1)
        val sidesText = if (sides.size == 1) {
            sides.single()
        } else {
            resources.getString(R.string.plan_dishes_and, sides.dropLast(1).joinToString(", "), sides.last())
        }
        resources.getString(R.string.plan_dishes_with, dishes.first(), sidesText)
    }
}

/** The digest for this kitchen state, as lines; empty when there's nothing to report. */
fun KitchenState.digestLines(): List<DigestLine> =
    DigestBuilder.build(snapshot, simulation)?.lines().orEmpty()

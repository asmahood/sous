package com.asmahood.sous.notifications.digest

import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.engine.digest.Digest
import com.asmahood.sous.engine.digest.DigestMarinade
import com.asmahood.sous.engine.digest.DigestMeal
import com.asmahood.sous.engine.digest.DigestThaw
import com.asmahood.sous.engine.digest.DigestUseSoonItem
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How the digest is worded (#52 AC2, AC4, AC5), for the notification and the Today card. */
@RunWith(RobolectricTestRunner::class)
class DigestTextTest {

    private val resources: Resources = ApplicationProvider.getApplicationContext<android.content.Context>().resources
    private val today = DIGEST_TODAY

    private fun meal(
        kind: SlotKind,
        vararg dishes: Pair<String, DishRole>,
        date: java.time.LocalDate = today,
        mealType: MealType = MealType.DINNER,
    ) = DigestMeal(
        date = date,
        mealType = mealType,
        kind = kind,
        mealId = 1,
        dishes = dishes.mapIndexed { i, (name, role) -> MealDish(id = i + 1L, mealId = 1, recipeId = i + 1L, recipeName = name, role = role) },
    )

    private fun useSoon(id: Long, name: String) =
        DigestUseSoonItem(id, InventoryKind.INGREDIENT, ingredientId = id, mealId = null, name = name, location = Location.FRIDGE, useBy = today)

    private fun thaw(id: Long, name: String, forMeal: DigestMeal) =
        DigestThaw.Ingredient(id, name, forMeal, ingredientId = id, amount = 200.0, baseUnit = BaseUnit.GRAM)

    private fun texts(digest: Digest) = digest.lines().map { it.text(resources) }

    @Test
    fun `tonight leads, then use soon, then thaw`() {
        val tomorrow = meal(SlotKind.COOK, "Salmon bowls" to DishRole.MAIN, date = today.plusDays(1))
        val digest = Digest(
            date = today,
            tonight = meal(SlotKind.COOK, "Tray bake chicken" to DishRole.MAIN, "Cajun rub" to DishRole.SEASONING, "Rice" to DishRole.SIDE),
            useSoon = listOf(useSoon(1, "Chicken thighs"), useSoon(2, "Spinach"), useSoon(3, "Cream"), useSoon(4, "Peas"), useSoon(5, "Feta")),
            thaw = listOf(thaw(6, "Salmon", tomorrow), thaw(7, "Salmon", tomorrow), thaw(8, "Peas", tomorrow)),
        )

        assertEquals(
            listOf(
                "Tonight: Tray bake chicken with Rice",
                "Use soon: Chicken thighs, Spinach, Cream, +2",
                "Thaw for tomorrow: Salmon, Peas",
            ),
            texts(digest),
        )
    }

    @Test
    fun `a leftovers night says so`() {
        val digest = Digest(today, tonight = meal(SlotKind.LEFTOVERS, "Chili" to DishRole.MAIN), useSoon = emptyList(), thaw = emptyList())

        assertEquals(listOf("Tonight: leftover Chili"), texts(digest))
    }

    @Test
    fun `a meal with two sides names both`() {
        val tonight = meal(SlotKind.COOK, "Chili" to DishRole.MAIN, "Rice" to DishRole.SIDE, "Slaw" to DishRole.SIDE)

        assertEquals(listOf("Tonight: Chili with Rice and Slaw"), texts(Digest(today, tonight, emptyList(), emptyList())))
    }

    @Test
    fun `use soon names each ingredient once and counts only the rest`() {
        val digest = Digest(today, null, listOf(useSoon(1, "Spinach"), useSoon(2, "Spinach"), useSoon(3, "Cream")), emptyList())

        assertEquals(listOf(DigestLine.UseSoon(listOf("Spinach", "Cream"), more = 0)), digest.lines())
        assertEquals(listOf("Use soon: Spinach, Cream"), texts(digest))
    }

    @Test
    fun `only thaw, with no tonight or use soon`() {
        val tomorrow = meal(SlotKind.LEFTOVERS, "Chili" to DishRole.MAIN, date = today.plusDays(1))
        val leftover = DigestThaw.Leftover(9, "Chili", tomorrow, sourceMealId = 1, portions = 2.0)

        assertEquals(listOf("Thaw for tomorrow: Chili"), texts(Digest(today, null, emptyList(), listOf(leftover))))
    }

    // ---- Marinades ----

    private fun marinade(
        startAt: LocalDateTime,
        forMeal: DigestMeal = meal(SlotKind.COOK, "Salmon" to DishRole.MAIN, "Teriyaki marinade" to DishRole.SEASONING, date = today.plusDays(1)),
        late: Boolean = false,
    ) = DigestMarinade(forMeal, recipeId = 2, name = "Teriyaki marinade", startAt = startAt, marinateMinHours = 21.0, marinateMaxHours = null, late = late)

    private fun marinadeText(marinade: DigestMarinade) = texts(Digest(today, null, emptyList(), emptyList(), listOf(marinade))).single()

    private fun time(hour: Int, minute: Int = 0): String =
        LocalTime.of(hour, minute).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(resources.configuration.locales[0]))

    @Test
    fun `a marinade to start this evening starts tonight`() {
        assertEquals(
            "Start Teriyaki marinade tonight for tomorrow’s Salmon",
            marinadeText(marinade(today.atTime(21, 0))),
        )
        assertEquals(
            "Start Teriyaki marinade tonight for tomorrow’s Salmon",
            marinadeText(marinade(today.atTime(MarinadeStart.TONIGHT_FROM))),
        )
    }

    @Test
    fun `a marinade to start earlier today says when`() {
        assertEquals("Start Teriyaki marinade at ${time(14)} for tomorrow’s Salmon", marinadeText(marinade(today.atTime(14, 0))))
    }

    @Test
    fun `a marinade to start tomorrow says tomorrow at`() {
        val tonight = meal(SlotKind.COOK, "Salmon" to DishRole.MAIN, date = today.plusDays(1))
        assertEquals(
            "Start Teriyaki marinade tomorrow at ${time(7, 30)} for tomorrow’s Salmon",
            marinadeText(marinade(today.plusDays(1).atTime(7, 30), forMeal = tonight)),
        )
    }

    @Test
    fun `a late marinade starts now, for tonight's dinner or today's lunch`() {
        val tonight = meal(SlotKind.COOK, "Salmon" to DishRole.MAIN)
        val lunch = meal(SlotKind.COOK, "Wraps" to DishRole.MAIN, mealType = MealType.LUNCH)
        assertEquals("Start Teriyaki marinade now for tonight’s Salmon", marinadeText(marinade(today.atTime(10, 0), tonight, late = true)))
        assertEquals("Start Teriyaki marinade now for today’s Wraps", marinadeText(marinade(today.atTime(9, 0), lunch, late = true)))
    }

    @Test
    fun `a meal further ahead is named by its weekday`() {
        // DIGEST_TODAY is a Wednesday: two days on is Friday.
        val friday = meal(SlotKind.COOK, "Brisket" to DishRole.MAIN, date = today.plusDays(2))
        assertEquals("Start Teriyaki marinade tomorrow at ${time(6)} for Friday’s Brisket", marinadeText(marinade(today.plusDays(1).atTime(6, 0), friday)))
    }

    @Test
    fun `a meal with no named dish is named by its meal`() {
        val unnamed = meal(SlotKind.COOK, "Teriyaki marinade" to DishRole.SEASONING, date = today.plusDays(1))
        assertEquals("Start Teriyaki marinade tonight for tomorrow’s dinner", marinadeText(marinade(today.atTime(20, 0), unnamed)))
    }

    @Test
    fun `marinades come last, one line each, with their recipe`() {
        val tomorrow = meal(SlotKind.COOK, "Salmon" to DishRole.MAIN, date = today.plusDays(1))
        val digest = Digest(
            date = today,
            tonight = null,
            useSoon = listOf(useSoon(1, "Spinach")),
            thaw = listOf(thaw(6, "Salmon", tomorrow)),
            marinades = listOf(marinade(today.atTime(20, 0)), marinade(today.atTime(22, 0)).copy(recipeId = 3, name = "Jerk marinade")),
        )

        val lines = digest.lines()
        assertEquals(4, lines.size)
        assertEquals(listOf(2L, 3L), lines.filterIsInstance<DigestLine.Marinade>().map { it.recipeId })
        assertEquals("Start Jerk marinade tonight for tomorrow’s Salmon", lines.last().text(resources))
    }

    @Test
    fun `marinating hours read like the recipe`() {
        assertEquals("4", marinateHoursText(4.0))
        assertEquals("2.5", marinateHoursText(2.5))
        assertEquals("1.3", marinateHoursText(1.25))
    }
}

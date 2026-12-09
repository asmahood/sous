package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.emptyKitchen
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LeftoverAllocatorTest {

    private val today = FIXTURE_TODAY
    private val tomorrow = today.plusDays(1)

    private fun fill(slots: List<LeftoverSlot>, unassigned: Int = 0) = LeftoverFill(slots, unassigned)

    // ---- suggestFill: order and slot portions ----

    @Test
    fun `dinner leftovers fill the next lunch then the next dinner`() {
        val result = LeftoverAllocator.suggestFill(emptyKitchen(), today, DINNER, portions = 3, useBy = null)
        result shouldBe fill(listOf(LeftoverSlot(tomorrow, LUNCH, 1), LeftoverSlot(tomorrow, DINNER, 2)))
    }

    @Test
    fun `lunch leftovers start with the same day's dinner`() {
        val result = LeftoverAllocator.suggestFill(emptyKitchen(), today, LUNCH, portions = 3, useBy = null)
        result shouldBe fill(listOf(LeftoverSlot(today, DINNER, 2), LeftoverSlot(tomorrow, LUNCH, 1)))
    }

    @Test
    fun `slots take the settings' portions for their meal type`() {
        val k = kitchen { settings { copy(lunchPortions = 2, dinnerPortions = 3) } }
        val result = LeftoverAllocator.suggestFill(k, today, DINNER, portions = 5, useBy = null)
        result shouldBe fill(listOf(LeftoverSlot(tomorrow, LUNCH, 2), LeftoverSlot(tomorrow, DINNER, 3)))
    }

    @Test
    fun `leftovers beyond the window stay unassigned`() {
        // Default maxLeftoverDays 2: Tue lunch, Tue dinner, Wed lunch, Wed dinner = 6 portions.
        val result = LeftoverAllocator.suggestFill(emptyKitchen(), today, DINNER, portions = 10, useBy = null)
        result shouldBe fill(
            listOf(
                LeftoverSlot(tomorrow, LUNCH, 1),
                LeftoverSlot(tomorrow, DINNER, 2),
                LeftoverSlot(today.plusDays(2), LUNCH, 1),
                LeftoverSlot(today.plusDays(2), DINNER, 2),
            ),
            unassigned = 4,
        )
    }

    // ---- suggestFill: occupied slots ----

    @Test
    fun `cook, leftovers and skip slots are passed over`() {
        val k = kitchen {
            val chili = recipe("Chili")
            val soup = recipe("Soup")
            planned(soup, on = tomorrow, mealType = LUNCH)
            val earlier = cooked(chili, on = today.minusDays(1), leftovers = 2)
            leftoversSlot(earlier, on = tomorrow, mealType = DINNER)
            skip(today.plusDays(2), LUNCH)
        }
        val result = LeftoverAllocator.suggestFill(k, today, DINNER, portions = 3, useBy = null)
        result shouldBe fill(listOf(LeftoverSlot(today.plusDays(2), DINNER, 2)), unassigned = 1)
    }

    @Test
    fun `a window with no empty slot leaves every portion unassigned`() {
        val k = kitchen {
            skip(tomorrow, LUNCH)
            skip(tomorrow, DINNER)
            skip(today.plusDays(2), LUNCH)
            skip(today.plusDays(2), DINNER)
        }
        LeftoverAllocator.suggestFill(k, today, DINNER, portions = 3, useBy = null) shouldBe fill(emptyList(), 3)
    }

    // ---- suggestFill: window ----

    @Test
    fun `max leftover days of zero allows only the same day`() {
        val k = kitchen { settings { copy(maxLeftoverDays = 0) } }
        LeftoverAllocator.suggestFill(k, today, LUNCH, portions = 3, useBy = null) shouldBe
            fill(listOf(LeftoverSlot(today, DINNER, 2)), unassigned = 1)
        LeftoverAllocator.suggestFill(k, today, DINNER, portions = 3, useBy = null) shouldBe fill(emptyList(), 3)
    }

    @Test
    fun `a longer max leftover days reaches later slots`() {
        val k = kitchen { settings { copy(maxLeftoverDays = 3) } }
        val result = LeftoverAllocator.suggestFill(k, today, DINNER, portions = 7, useBy = null)
        result.slots.last() shouldBe LeftoverSlot(today.plusDays(3), LUNCH, 1)
        result.unassigned shouldBe 0
    }

    @Test
    fun `use-by earlier than the max days cuts the window, use-by day included`() {
        val result = LeftoverAllocator.suggestFill(emptyKitchen(), today, DINNER, portions = 6, useBy = tomorrow)
        result shouldBe fill(listOf(LeftoverSlot(tomorrow, LUNCH, 1), LeftoverSlot(tomorrow, DINNER, 2)), 3)
    }

    @Test
    fun `use-by later than the max days doesn't extend the window`() {
        val result = LeftoverAllocator.suggestFill(
            emptyKitchen(), today, DINNER, portions = 10, useBy = today.plusDays(10),
        )
        result.slots.maxOf { it.date } shouldBe today.plusDays(2)
        result.unassigned shouldBe 4
    }

    @Test
    fun `use-by before the first slot fills nothing`() {
        LeftoverAllocator.suggestFill(emptyKitchen(), today, DINNER, portions = 2, useBy = today) shouldBe
            fill(emptyList(), 2)
    }

    @Test
    fun `slots before today are never suggested`() {
        // Cooked two days ago at dinner: yesterday's slots are past, today's are in the window.
        val result = LeftoverAllocator.suggestFill(
            emptyKitchen(), today.minusDays(2), DINNER, portions = 4, useBy = null,
        )
        result shouldBe fill(listOf(LeftoverSlot(today, LUNCH, 1), LeftoverSlot(today, DINNER, 2)), 1)
    }

    // ---- suggestFill: no partial slots ----

    @Test
    fun `a slot needing more than is left is passed over for a later one that fits`() {
        // 2 portions: Tue lunch takes 1, Tue dinner needs 2 (only 1 left), Wed lunch takes 1.
        val result = LeftoverAllocator.suggestFill(emptyKitchen(), today, DINNER, portions = 2, useBy = null)
        result shouldBe fill(listOf(LeftoverSlot(tomorrow, LUNCH, 1), LeftoverSlot(today.plusDays(2), LUNCH, 1)))
    }

    @Test
    fun `a remainder no slot fits stays unassigned`() {
        val k = kitchen { settings { copy(lunchPortions = 2, maxLeftoverDays = 1) } }
        // Tue lunch 2 + Tue dinner 2 = 4; 1 left with no slot small enough.
        LeftoverAllocator.suggestFill(k, today, DINNER, portions = 5, useBy = null) shouldBe
            fill(listOf(LeftoverSlot(tomorrow, LUNCH, 2), LeftoverSlot(tomorrow, DINNER, 2)), unassigned = 1)
    }

    @Test
    fun `no portions or negative portions give an empty fill`() {
        LeftoverAllocator.suggestFill(emptyKitchen(), today, DINNER, portions = 0, useBy = null) shouldBe
            fill(emptyList(), 0)
        LeftoverAllocator.suggestFill(emptyKitchen(), today, DINNER, portions = -3, useBy = null) shouldBe
            fill(emptyList(), 0)
    }

    @Test
    fun `the fill is deterministic`() {
        val k = kitchen {
            val chili = recipe("Chili")
            planned(chili, on = tomorrow, mealType = DINNER)
        }
        val first = LeftoverAllocator.suggestFill(k, today, LUNCH, portions = 4, useBy = today.plusDays(2))
        val second = LeftoverAllocator.suggestFill(k, today, LUNCH, portions = 4, useBy = today.plusDays(2))
        first shouldBe second
        first shouldBe fill(
            listOf(
                LeftoverSlot(today, DINNER, 2),
                LeftoverSlot(tomorrow, LUNCH, 1),
                LeftoverSlot(today.plusDays(2), LUNCH, 1),
            ),
        )
    }

    // ---- unassignedPortions: cooked meals ----

    @Test
    fun `a cooked meal with no leftover slots has all its leftovers unassigned`() {
        lateinit var meal: Meal
        val k = kitchen { meal = cooked(recipe("Chili"), on = today, portions = 6, leftovers = 4) }
        LeftoverAllocator.unassignedPortions(k, meal.id) shouldBe 4
    }

    @Test
    fun `leftover slots of the meal are subtracted, overrides and eaten slots included`() {
        lateinit var meal: Meal
        val k = kitchen {
            val chili = recipe("Chili")
            meal = cooked(chili, on = today.minusDays(1), portions = 8, leftovers = 6)
            leftoversSlot(meal, on = today, mealType = LUNCH) // 1, eaten below
            leftoversSlot(meal, on = today, mealType = DINNER) // 2
            leftoversSlot(meal, on = tomorrow, mealType = LUNCH, portions = 2)
        }
        val eaten = k.copy(
            planSlots = k.planSlots.map {
                if (it.date == today && it.mealType == LUNCH) it.copy(consumedAt = k.now) else it
            },
        )
        LeftoverAllocator.unassignedPortions(k, meal.id) shouldBe 1
        LeftoverAllocator.unassignedPortions(eaten, meal.id) shouldBe 1
    }

    @Test
    fun `leftover slots of other meals don't count`() {
        lateinit var chili: Meal
        val k = kitchen {
            chili = cooked(recipe("Chili"), on = today.minusDays(1), portions = 5, leftovers = 3)
            val soup = cooked(recipe("Soup"), on = today.minusDays(1), mealType = LUNCH, portions = 3, leftovers = 2)
            leftoversSlot(soup, on = today, mealType = DINNER)
        }
        LeftoverAllocator.unassignedPortions(k, chili.id) shouldBe 3
    }

    @Test
    fun `over-assigned leftovers floor at zero`() {
        lateinit var meal: Meal
        val k = kitchen {
            meal = cooked(recipe("Chili"), on = today.minusDays(1), portions = 3, leftovers = 1)
            leftoversSlot(meal, on = today, mealType = DINNER)
        }
        LeftoverAllocator.unassignedPortions(k, meal.id) shouldBe 0
    }

    @Test
    fun `a cooked meal with no leftovers has none unassigned`() {
        lateinit var meal: Meal
        val k = kitchen { meal = cooked(recipe("Chili"), on = today, leftovers = 0) }
        LeftoverAllocator.unassignedPortions(k, meal.id) shouldBe 0
    }

    @Test
    fun `a cooked meal that never recorded leftovers falls back to portions minus its cook slot`() {
        lateinit var meal: Meal
        val k = kitchen { meal = cooked(recipe("Chili"), on = today, portions = 5) }
        k.meals.single().leftoverPortions shouldBe null
        LeftoverAllocator.unassignedPortions(k, meal.id) shouldBe 3
    }

    // ---- unassignedPortions: planned meals ----

    @Test
    fun `a planned meal's leftovers are its portions minus its cook slot's`() {
        lateinit var meal: Meal
        val k = kitchen {
            meal = planned(recipe("Chili"), on = tomorrow, mealType = DINNER)
        }
        // planned() without portions cooks the slot default: nothing left over.
        LeftoverAllocator.unassignedPortions(k, meal.id) shouldBe 0

        val bigger = k.copy(meals = k.meals.map { it.copy(portions = 6) })
        LeftoverAllocator.unassignedPortions(bigger, meal.id) shouldBe 4
    }

    @Test
    fun `a planned meal's cook slot override is what's eaten now`() {
        lateinit var meal: Meal
        val k = kitchen {
            meal = planned(recipe("Chili"), on = tomorrow, mealType = DINNER, portions = 3)
            leftoversSlot(meal, on = today.plusDays(2), mealType = LUNCH)
        }
        // Cook 3, slot override 3 eaten: nothing left, assigned lunch floors at 0.
        LeftoverAllocator.unassignedPortions(k, meal.id) shouldBe 0

        val cookSix = k.copy(meals = k.meals.map { it.copy(portions = 6) })
        // 6 cooked − 3 eaten − 1 assigned.
        LeftoverAllocator.unassignedPortions(cookSix, meal.id) shouldBe 2
    }

    @Test
    fun `a planned meal with no cook slot counts all its portions as leftovers`() {
        val meal = Meal(id = 1, status = MealStatus.PLANNED, portions = 4, createdAt = emptyKitchen().now)
        val k = emptyKitchen().copy(
            meals = listOf(meal),
            planSlots = listOf(PlanSlot(tomorrow, LUNCH, SlotKind.LEFTOVERS, mealId = 1)),
        )
        LeftoverAllocator.unassignedPortions(k, 1) shouldBe 3
    }

    @Test
    fun `an unknown meal has none unassigned`() {
        LeftoverAllocator.unassignedPortions(emptyKitchen(), 42) shouldBe 0
    }

    // ---- suggestFill: eligible slots ----

    @Test
    fun `only eligible slots are filled`() {
        val result = LeftoverAllocator.suggestFill(
            emptyKitchen(),
            today,
            DINNER,
            portions = 3,
            useBy = null,
            eligible = { date, mealType -> !(date == tomorrow && mealType == LUNCH) },
        )
        result shouldBe fill(listOf(LeftoverSlot(tomorrow, DINNER, 2), LeftoverSlot(today.plusDays(2), LUNCH, 1)))
    }
}

package com.asmahood.sous.engine.snapshot

import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.TrackingMode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalTime

/** The fixture builder produces linked, valid data that later engine tests rely on. */
class KitchenFixturesTest {

    private val today = FIXTURE_TODAY

    @Test
    fun `an empty kitchen has the default settings at the fixture time`() {
        val k = emptyKitchen()
        k.settings shouldBe DEFAULT_KITCHEN_SETTINGS
        k.today shouldBe today
        k.currentTime shouldBe FIXTURE_TIME
        k.inventory.shouldBeEmpty()
        kitchen(time = LocalTime.of(20, 0)).currentTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `ids count up per table and lines link to their recipe`() {
        val k = kitchen {
            val beef = ingredient("Beef", protein = Protein.BEEF)
            val salt = staple("Salt")
            recipe("Chili") {
                line(beef, 500.0, "g")
                line(salt)
            }
            recipe("Burger") { line(beef, 200.0, "g") }
        }
        k.ingredients.map { it.id } shouldBe listOf(1L, 2L)
        k.ingredients[1].trackingMode shouldBe TrackingMode.LEVEL
        k.ingredients[1].neverExpires shouldBe true
        k.recipes.map { it.id } shouldBe listOf(1L, 2L)
        k.recipeIngredients.map { Triple(it.id, it.recipeId, it.position) } shouldBe
            listOf(Triple(1L, 1L, 0), Triple(2L, 1L, 1), Triple(3L, 2L, 0))
        k.recipeIngredients[0].originalText shouldBe "500.0 g Beef"
        k.recipeIngredients[1].originalText shouldBe "Salt"
    }

    @Test
    fun `stock follows the ingredient's tracking mode`() {
        val k = kitchen {
            val rice = ingredient("Rice", usualLocation = Location.PANTRY)
            stock(rice, 1000.0)
            stock(rice, 200.0, location = Location.FREEZER, frozenOn = today, openedOn = today.minusDays(1))
            val oil = staple("Oil")
            stock(oil)
            stock(oil, level = Level.OUT)
            shouldThrow<IllegalArgumentException> { stock(rice) }
        }
        val (pantry, freezer, full, out) = k.inventory
        pantry.location shouldBe Location.PANTRY
        pantry.useBy shouldBe today.plusDays(7)
        freezer.location shouldBe Location.FREEZER
        freezer.frozenAt shouldBe today.atStartOfDay(FIXTURE_ZONE).toInstant()
        freezer.openedAt shouldBe today.minusDays(1).atStartOfDay(FIXTURE_ZONE).toInstant()
        full.level shouldBe Level.FULL
        full.useBy shouldBe null
        out.level shouldBe Level.OUT
    }

    @Test
    fun `a cooked meal has its dish, cook slot and leftovers`() {
        val k = kitchen {
            val chili = recipe("Chili", leftoversKeepDays = 4)
            val bread = recipe("Bread")
            cooked(chili, on = today.minusDays(1), rating = Rating.UP, sides = listOf(bread), leftovers = 3)
            cooked(bread, on = today.minusDays(2), mealType = MealType.LUNCH, leftovers = 0)
        }
        val meal = k.meals[0]
        meal.status shouldBe MealStatus.COOKED
        meal.portions shouldBe 2
        meal.leftoverPortions shouldBe 3
        meal.cookedAt shouldBe today.minusDays(1).atTime(18, 0).atZone(FIXTURE_ZONE).toInstant()
        k.dishesOf(meal.id).map { it.recipeName to it.rating } shouldBe listOf("Chili" to Rating.UP, "Bread" to null)
        k.dishesOf(meal.id)[0].ratedAt shouldBe meal.cookedAt
        k.cookSlotOf(meal.id)?.portions shouldBe null

        val leftover = k.leftovers.single()
        leftover.kind shouldBe InventoryKind.LEFTOVER
        leftover.mealId shouldBe meal.id
        leftover.amount shouldBe 3.0
        leftover.useBy shouldBe today.plusDays(3)

        k.meals[1].portions shouldBe 1
    }

    @Test
    fun `planned meals and slots`() {
        val k = kitchen {
            settings { copy(dinnerPortions = 4) }
            val soup = recipe("Soup")
            val meal = planned(soup, on = today)
            planned(soup, on = today.plusDays(1), portions = 6)
            leftoversSlot(meal, on = today.plusDays(1), portions = 2)
            skip(today.plusDays(2))
        }
        k.meals.map { it.portions } shouldBe listOf(4, 6)
        k.planSlots.map { it.kind } shouldBe listOf(SlotKind.COOK, SlotKind.COOK, SlotKind.LEFTOVERS, SlotKind.SKIP)
        k.planSlots[2].mealId shouldBe 1L
        k.portionsFor(today.plusDays(1), MealType.LUNCH) shouldBe 2
    }
}

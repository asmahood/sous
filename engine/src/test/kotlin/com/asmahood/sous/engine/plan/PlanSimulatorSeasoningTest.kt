package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder.Part
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** [PlanSimulator] with planned rubs and marinades and their made-ahead batches (#14 AC5, AC6). */
class PlanSimulatorSeasoningTest {

    private val today = FIXTURE_TODAY

    @Test
    fun `a planned rub reserves its spices at the meal's portions`() {
        val k = kitchen {
            val paprika = ingredient("Paprika")
            val cumin = ingredient("Cumin")
            stock(paprika, 50.0) // 1
            val chicken = recipe("Roast chicken")
            val rub = recipe("Smoky rub", type = RecipeType.SPICE_RUB) {
                line(paprika, 20.0, "g")
                line(cumin, 8.0, "g")
            }
            planned(chicken, on = today.plusDays(1), portions = 2, seasonings = listOf(rub))
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.map { it.batchId to it.amount } shouldBe listOf(1L to 10.0)
        sim.shortfalls shouldBe listOf(Shortfall(mealId = 1, ingredientId = 2, needed = 4.0, missing = 4.0))
    }

    @Test
    fun `a made-ahead batch stands in for the rub's spices`() {
        val k = kitchen {
            val paprika = ingredient("Paprika")
            val cumin = ingredient("Cumin")
            stock(paprika, 50.0)
            val chicken = recipe("Roast chicken")
            val rub = recipe("Smoky rub", type = RecipeType.SPICE_RUB) {
                line(paprika, 20.0, "g")
                line(cumin, 8.0, "g")
            }
            prepared(rub, level = Level.LOW)
            planned(chicken, on = today.plusDays(1), seasonings = listOf(rub))
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.shouldBeEmpty()
        sim.shortfalls.shouldBeEmpty()
        sim.availableNow(1).amount shouldBe 50.0
    }

    @Test
    fun `a batch that expires before the meal doesn't stand in`() {
        val k = kitchen {
            val cumin = ingredient("Cumin")
            val chicken = recipe("Roast chicken")
            val rub = recipe("Smoky rub", type = RecipeType.SPICE_RUB) { line(cumin, 8.0, "g") }
            prepared(rub, useBy = today.plusDays(1))
            planned(chicken, on = today.plusDays(2), seasonings = listOf(rub))
        }
        PlanSimulator.simulate(k).shortfalls shouldBe
            listOf(Shortfall(mealId = 1, ingredientId = 1, needed = 4.0, missing = 4.0))
    }

    @Test
    fun `a made-ahead batch of a main's own recipe doesn't skip the main`() {
        val k = kitchen {
            val cumin = ingredient("Cumin")
            val stew = recipe("Stew") { line(cumin, 8.0, "g") }
            prepared(stew)
            planned(stew, on = today.plusDays(1))
        }
        PlanSimulator.simulate(k).shortfalls.map { it.ingredientId } shouldBe listOf(1L)
    }

    @Test
    fun `a made-ahead batch's to taste and staple lines aren't covered by substitutes`() {
        val k = kitchen {
            val salt = staple("Salt")
            val pepper = ingredient("Pepper")
            val chili = ingredient("Chili flakes")
            stock(chili, 20.0)
            substitution(salt, 1.0, "g", Part(chili, 1.0, "g"))
            substitution(pepper, 1.0, "g", Part(chili, 1.0, "g"))
            val chicken = recipe("Roast chicken")
            val rub = recipe("Smoky rub", type = RecipeType.SPICE_RUB) {
                line(salt)
                line(pepper)
            }
            prepared(rub)
            planned(chicken, on = today.plusDays(1), seasonings = listOf(rub))
        }
        PlanSimulator.simulate(k).covers.shouldBeEmpty()
    }

    // ---- Thaw (#253) ----

    @Test
    fun `a frozen made-ahead batch is reported to thaw`() {
        val k = kitchen {
            val cumin = ingredient("Cumin")
            val chicken = recipe("Roast chicken")
            val rub = recipe("Cajun rub", type = RecipeType.SPICE_RUB) { line(cumin, 8.0, "g") }
            prepared(rub, location = Location.FREEZER)
            planned(chicken, on = today.plusDays(1), seasonings = listOf(rub))
        }
        val sim = PlanSimulator.simulate(k)
        sim.frozenMadeAheadOf(1) shouldBe listOf(FrozenMadeAhead(mealId = 1, batchId = 1, recipeId = 2))
        sim.frozenDrawsOf(1).shouldBeEmpty()
        sim.shortfalls.shouldBeEmpty()
    }

    @Test
    fun `a made-ahead batch out of the freezer isn't reported`() {
        val k = kitchen {
            val chicken = recipe("Roast chicken")
            val rub = recipe("Cajun rub", type = RecipeType.SPICE_RUB)
            prepared(rub, location = Location.FREEZER)
            prepared(rub, location = Location.FRIDGE)
            planned(chicken, on = today.plusDays(1), seasonings = listOf(rub))
        }
        PlanSimulator.simulate(k).frozenMadeAhead.shouldBeEmpty()
    }
}

package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.DishRole
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CookSessionPlannerTest {

    private val chicken = CookSessionDish(1, "Roast chicken", DishRole.MAIN, listOf("Heat oven.", "Roast 1 hour."))
    private val rub = CookSessionDish(2, "Paprika rub", DishRole.SEASONING, listOf("Mix spices.", "Rub on chicken."))
    private val marinade = CookSessionDish(3, "Lemon marinade", DishRole.SEASONING, listOf("Whisk.", "Marinate 4 hours."))
    private val rice = CookSessionDish(4, "Rice", DishRole.SIDE, listOf("Simmer 20 minutes."))
    private val salad = CookSessionDish(5, "Salad", DishRole.SIDE, listOf("Toss."))
    private val wontFit = TonightCaveat.MarinadeWontFit(marinateMinHours = 4.0, hoursUntilDinner = 1.5)

    private fun text(dish: CookSessionDish, i: Int, caveat: TonightCaveat.MarinadeWontFit? = null) =
        CookStep.Text(dish.recipeId, dish.steps[i], StepDurations.find(dish.steps[i]), caveat)

    private fun steps(dish: CookSessionDish) = dish.steps.indices.map { text(dish, it) }

    @Test
    fun `a single recipe is one tab of its steps with their durations`() {
        val session = CookSessionPlanner.plan(listOf(chicken), emptySet())

        session shouldBe CookSession(listOf(CookTab(1, "Roast chicken", DishRole.MAIN, steps(chicken))))
        val roast = session.tabs.single().steps[1] as CookStep.Text
        roast.durations.single().seconds shouldBe 3600
        roast.recipeId shouldBe 1
    }

    @Test
    fun `the rub's steps come first in the main's tab, tagged with the rub`() {
        val session = CookSessionPlanner.plan(listOf(chicken, rub), emptySet())

        session.tabs.single() shouldBe CookTab(1, "Roast chicken", DishRole.MAIN, steps(rub) + steps(chicken))
        session.tabs.single().steps.map { it.recipeId } shouldBe listOf(2L, 2L, 1L, 1L)
    }

    @Test
    fun `a made-ahead marinade is one step in place of its steps`() {
        val session = CookSessionPlanner.plan(listOf(marinade, chicken), setOf(3L))

        session.tabs.single().steps shouldBe listOf(CookStep.UseMadeAhead(3)) + steps(chicken)
    }

    @Test
    fun `a made-ahead marinade that won't fit keeps the caveat`() {
        val session = CookSessionPlanner.plan(listOf(chicken, marinade), setOf(3L), wontFit)

        session.tabs.single().steps shouldBe listOf(CookStep.UseMadeAhead(3, wontFit)) + steps(chicken)
    }

    @Test
    fun `the caveat is on the marinade's first step only`() {
        val session = CookSessionPlanner.plan(listOf(chicken, marinade), emptySet(), wontFit)

        session.tabs.single().steps shouldBe
            listOf(text(marinade, 0, wontFit), text(marinade, 1)) + steps(chicken)
    }

    @Test
    fun `the caveat is dropped without a seasoning`() {
        val session = CookSessionPlanner.plan(listOf(chicken), emptySet(), wontFit)

        session.tabs.single().steps.map { it.marinadeWontFit } shouldBe listOf(null, null)
    }

    @Test
    fun `made-ahead ids only replace seasonings`() {
        val session = CookSessionPlanner.plan(listOf(chicken, rice), setOf(1L, 4L))

        session.tabs.map { it.steps } shouldBe listOf(steps(chicken), steps(rice))
    }

    @Test
    fun `a composed meal has the main's tab then each side in order`() {
        val session = CookSessionPlanner.plan(listOf(salad, rice, chicken, rub), emptySet())

        session.tabs shouldBe listOf(
            CookTab(1, "Roast chicken", DishRole.MAIN, steps(rub) + steps(chicken)),
            CookTab(5, "Salad", DishRole.SIDE, steps(salad)),
            CookTab(4, "Rice", DishRole.SIDE, steps(rice)),
        )
    }

    @Test
    fun `a dish without steps has a no-steps step`() {
        val session = CookSessionPlanner.plan(
            listOf(chicken.copy(steps = emptyList()), rice.copy(steps = emptyList())),
            emptySet(),
        )

        session.tabs.map { it.steps } shouldBe listOf(listOf(CookStep.NoSteps(1)), listOf(CookStep.NoSteps(4)))
    }

    @Test
    fun `a seasoning without steps is a no-steps step before the main's, with the caveat`() {
        val session = CookSessionPlanner.plan(listOf(chicken, marinade.copy(steps = emptyList())), emptySet(), wontFit)

        session.tabs.single().steps shouldBe listOf(CookStep.NoSteps(3, wontFit)) + steps(chicken)
    }

    @Test
    fun `without a main each seasoning has its own tab before the sides`() {
        val session = CookSessionPlanner.plan(listOf(rice, rub, marinade), setOf(3L), wontFit)

        session.tabs shouldBe listOf(
            CookTab(2, "Paprika rub", DishRole.SEASONING, listOf(text(rub, 0, wontFit), text(rub, 1))),
            CookTab(3, "Lemon marinade", DishRole.SEASONING, listOf(CookStep.UseMadeAhead(3))),
            CookTab(4, "Rice", DishRole.SIDE, steps(rice)),
        )
    }

    @Test
    fun `no dishes is an empty session`() {
        CookSessionPlanner.plan(emptyList(), emptySet()).tabs.shouldBeEmpty()
    }

    @Test
    fun `two mains are rejected`() {
        shouldThrow<IllegalArgumentException> {
            CookSessionPlanner.plan(listOf(chicken, chicken.copy(recipeId = 9)), emptySet())
        }
    }

    // ---- A side's own seasoning (#364) ----

    private val glaze = CookSessionDish(6, "Honey glaze", DishRole.SEASONING, listOf("Melt butter.", "Stir in honey."), forRecipeId = 4)

    @Test
    fun `a side's glaze goes first in the side's tab and the main's rub in the main's`() {
        val session = CookSessionPlanner.plan(listOf(chicken, rice, rub, glaze), emptySet())

        session shouldBe CookSession(
            listOf(
                CookTab(1, "Roast chicken", DishRole.MAIN, steps(rub) + steps(chicken)),
                CookTab(4, "Rice", DishRole.SIDE, steps(glaze) + steps(rice)),
            ),
        )
    }

    @Test
    fun `a made-ahead glaze is one step in the side's tab, and a marinade caveat stays with the main`() {
        val session = CookSessionPlanner.plan(listOf(chicken, rice, glaze, marinade), setOf(6L), wontFit)

        session.tabs[0].steps shouldBe listOf(text(marinade, 0, wontFit), text(marinade, 1)) + steps(chicken)
        session.tabs[1].steps shouldBe listOf(CookStep.UseMadeAhead(6)) + steps(rice)
    }

    @Test
    fun `a side cooked alone with its glaze has one tab`() {
        val session = CookSessionPlanner.plan(listOf(rice, glaze), emptySet())

        session.tabs.single() shouldBe CookTab(4, "Rice", DishRole.SIDE, steps(glaze) + steps(rice))
    }

    @Test
    fun `a glaze for a side that isn't cooked is treated as the main's`() {
        val session = CookSessionPlanner.plan(listOf(chicken, glaze.copy(forRecipeId = 99)), emptySet())

        session.tabs.single().steps.map { it.recipeId } shouldBe listOf(6L, 6L, 1L, 1L)
    }
}

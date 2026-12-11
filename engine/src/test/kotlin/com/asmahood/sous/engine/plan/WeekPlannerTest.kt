package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.score.ScoreFactor
import com.asmahood.sous.engine.score.ScoringWeights
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate

class WeekPlannerTest {

    // FIXTURE_TODAY is a Monday. Default settings: dinner 2, lunch 1, max leftover days 2.
    private val mon = FIXTURE_TODAY
    private val tue = mon.plusDays(1)
    private val wed = mon.plusDays(2)
    private val thu = mon.plusDays(3)

    private fun days(from: LocalDate, count: Int): Set<LocalDate> = (0 until count).map { from.plusDays(it.toLong()) }.toSet()

    private fun propose(
        kitchen: KitchenSnapshot,
        dates: Set<LocalDate>,
        cookDinners: Set<LocalDate>,
        fixed: List<FixedSession> = emptyList(),
        weights: ScoringWeights = ScoringWeights.PLANNER,
    ) = WeekPlanner.propose(kitchen, WeekPlanRequest(dates, cookDinners, fixed), weights)

    private fun slot(date: LocalDate, mealType: MealType) = SlotRef(date, mealType)

    /** A kitchen with one main that needs nothing. */
    private fun oneMain(keepDays: Int? = null, block: KitchenBuilder.() -> Unit = {}) =
        kitchen {
            recipe("Stew", leftoversKeepDays = keepDays)
            block()
        }

    @Nested
    inner class Sizing {

        @Test
        fun `a session covers the empty slots until the next cook dinner, that day's lunch included`() {
            val proposal = propose(oneMain(), days(mon, 4), setOf(mon, wed))

            val monday = proposal.sessions[0].pick!!
            monday.portions shouldBe 2 + 1 + 2 + 1
            monday.leftovers shouldBe LeftoverFill(
                listOf(LeftoverSlot(tue, LUNCH, 1), LeftoverSlot(tue, DINNER, 2), LeftoverSlot(wed, LUNCH, 1)),
                unassigned = 0,
            )
            val wednesday = proposal.sessions[1].pick!!
            wednesday.portions shouldBe 2 + 1 + 2
            wednesday.leftovers.slots shouldContainExactly listOf(LeftoverSlot(thu, LUNCH, 1), LeftoverSlot(thu, DINNER, 2))
            proposal.gaps shouldContainExactly listOf(slot(mon, LUNCH))
        }

        @Test
        fun `the window stops at the max leftover days`() {
            val proposal = propose(oneMain(), days(mon, 4), setOf(mon))

            proposal.sessions.single().pick!!.portions shouldBe 2 + 3 + 3
            proposal.gaps shouldContainExactly listOf(slot(mon, LUNCH), slot(thu, LUNCH), slot(thu, DINNER))
        }

        @Test
        fun `a recipe covers only the slots its leftovers keep for`() {
            val proposal = propose(oneMain(keepDays = 1), days(mon, 3), setOf(mon))

            val pick = proposal.sessions.single().pick!!
            pick.portions shouldBe 2 + 3
            pick.leftovers.slots shouldContainExactly listOf(LeftoverSlot(tue, LUNCH, 1), LeftoverSlot(tue, DINNER, 2))
            proposal.gaps shouldContainExactly listOf(slot(mon, LUNCH), slot(wed, LUNCH), slot(wed, DINNER))
        }

        @Test
        fun `slots take the settings' portions`() {
            val k = oneMain { settings { copy(lunchPortions = 2, dinnerPortions = 3) } }
            val proposal = propose(k, days(mon, 2), setOf(mon))

            proposal.sessions.single().pick!!.portions shouldBe 3 + 2 + 3
        }

        @Test
        fun `days that aren't being planned are skipped`() {
            val proposal = propose(oneMain(), setOf(mon, wed), setOf(mon))

            val pick = proposal.sessions.single().pick!!
            pick.portions shouldBe 2 + 1 + 2
            pick.leftovers.slots shouldContainExactly listOf(LeftoverSlot(wed, LUNCH, 1), LeftoverSlot(wed, DINNER, 2))
            proposal.gaps shouldContainExactly listOf(slot(mon, LUNCH))
        }

        @Test
        fun `with no max leftover days a session is just the dinner`() {
            val k = oneMain { settings { copy(maxLeftoverDays = 0) } }
            val proposal = propose(k, days(mon, 2), setOf(mon))

            proposal.sessions.single().pick!!.portions shouldBe 2
            proposal.sessions.single().pick!!.leftovers shouldBe LeftoverFill(emptyList(), 0)
        }

        @Test
        fun `days before today are never filled or listed as gaps`() {
            val proposal = propose(oneMain(), setOf(mon.minusDays(1), mon, tue), setOf(mon))

            proposal.gaps shouldContainExactly listOf(slot(mon, LUNCH))
        }
    }

    @Nested
    inner class ExistingPlan {

        @Test
        fun `planned and skipped slots are kept and not covered`() {
            val k = kitchen {
                val stew = recipe("Stew")
                skip(tue, LUNCH)
                planned(stew, on = wed)
            }
            val proposal = propose(k, days(mon, 3), setOf(mon, wed))

            proposal.sessions[0].status shouldBe SessionStatus.PROPOSED
            proposal.sessions[0].pick!!.leftovers.slots shouldContainExactly
                listOf(LeftoverSlot(tue, DINNER, 2), LeftoverSlot(wed, LUNCH, 1))
            proposal.sessions[1].status shouldBe SessionStatus.KEPT
            proposal.sessions[1].pick shouldBe null
            proposal.gaps shouldContainExactly listOf(slot(mon, LUNCH))
        }

        @Test
        fun `existing leftover slots are kept`() {
            val k = kitchen {
                val stew = recipe("Stew")
                val meal = planned(stew, on = mon.minusDays(1))
                leftoversSlot(meal, on = tue, mealType = LUNCH)
            }
            val proposal = propose(k, days(mon, 2), setOf(mon))

            proposal.sessions.single().pick!!.leftovers.slots shouldContainExactly listOf(LeftoverSlot(tue, DINNER, 2))
        }

        @Test
        fun `a planned meal's stock isn't available to the proposal`() {
            val k = kitchen {
                val beef = ingredient("Beef")
                stock(beef, 500.0)
                val chili = recipe("Chili", servings = 2) { line(beef, 500.0, "g") }
                planned(chili, on = thu)
            }
            val proposal = propose(k, days(mon, 1), setOf(mon))

            val pick = proposal.sessions.single().pick!!
            pick.scored.match.bucket shouldBe Bucket.ALMOST
            pick.scored.match.lines.single().status shouldBe LineStatus.Missing
        }
    }

    @Nested
    inner class SequentialStock {

        @Test
        fun `stock an earlier session uses isn't available to a later one`() {
            val k = kitchen {
                val beef = ingredient("Beef")
                stock(beef, 1000.0)
                recipe("Chili", servings = 6) { line(beef, 1000.0, "g") }
            }
            val proposal = propose(k, days(mon, 4), setOf(mon, wed))

            val monday = proposal.sessions[0].pick!!
            monday.portions shouldBe 6
            monday.scored.match.bucket shouldBe Bucket.READY
            val wednesday = proposal.sessions[1].pick!!
            wednesday.scored.match.lines.single().status shouldBe LineStatus.Missing
        }

        @Test
        fun `expiring stock goes to the earliest session and isn't counted after its use-by`() {
            val k = kitchen {
                val chicken = ingredient("Chicken")
                val pasta = ingredient("Pasta")
                stock(chicken, 1000.0, useBy = tue)
                stock(pasta, 1000.0)
                recipe("Chicken curry", servings = 6) { line(chicken, 600.0, "g") }
                recipe("Aglio olio", servings = 6) { line(pasta, 300.0, "g") }
            }
            val proposal = propose(k, days(mon, 4), setOf(mon, wed))

            val monday = proposal.sessions[0]
            monday.pick!!.recipe.name shouldBe "Chicken curry"
            (monday.pick!!.scored.score.pointsFor(ScoreFactor.USE_SOON) > 0) shouldBe true
            val wednesday = proposal.sessions[1]
            wednesday.pick!!.recipe.name shouldBe "Aglio olio"
            val curry = wednesday.candidates.single { it.recipe.name == "Chicken curry" }
            curry.scored.match.lines.single().status shouldBe LineStatus.Missing
            curry.scored.score.pointsFor(ScoreFactor.USE_SOON) shouldBe 0.0
        }

        @Test
        fun `stock past its use-by on the session's day isn't counted even if nothing used it`() {
            val k = kitchen {
                val chicken = ingredient("Chicken")
                stock(chicken, 1000.0, useBy = tue)
                recipe("Chicken curry", servings = 2) { line(chicken, 200.0, "g") }
            }
            val proposal = propose(k, days(mon, 4), setOf(wed))

            proposal.sessions.single().pick!!.scored.match.lines.single().status shouldBe LineStatus.Missing
        }

        @Test
        fun `level staples expired by the session's day count as out`() {
            val k = kitchen {
                val salt = staple("Salt")
                stock(salt, useBy = tue)
                recipe("Soup") { line(salt) }
            }
            val proposal = propose(k, days(mon, 3), setOf(mon, wed))

            proposal.sessions[0].pick!!.scored.match.bucket shouldBe Bucket.READY
            proposal.sessions[1].pick!!.scored.match.bucket shouldBe Bucket.ALMOST
        }
    }

    @Nested
    inner class Nutrition {

        /**
         * Two Ready mains that score the same without preferences: "A bacon" (caution for
         * sodium) and "B lentils" (High in fibre). With [withNutrition] false, no nutrition data.
         */
        private fun twoMains(
            favour: Set<Nutrient> = emptySet(),
            goEasy: Set<Nutrient> = emptySet(),
            withNutrition: Boolean = true,
        ) = kitchen {
            val bacon = ingredient("Bacon")
            val lentils = ingredient("Lentils")
            if (withNutrition) {
                nutrition(bacon, sodiumMg = 2_000.0)
                nutrition(lentils, fibreG = 10.0)
            }
            stock(bacon, 400.0)
            stock(lentils, 400.0)
            recipe("A bacon") { line(bacon, 400.0, "g") }
            recipe("B lentils") { line(lentils, 400.0, "g") }
            settings { copy(nutrition = nutrition.copy(favour = favour, goEasy = goEasy)) }
        }

        private fun pickOn(k: KitchenSnapshot) = propose(k, setOf(mon), setOf(mon)).sessions.single().pick!!

        @Test
        fun `AC4 - favoured nutrients change the pick`() {
            pickOn(twoMains()).recipe.name shouldBe "A bacon"
            val pick = pickOn(twoMains(favour = setOf(Nutrient.FIBRE)))
            pick.recipe.name shouldBe "B lentils"
            pick.scored.score.pointsFor(ScoreFactor.NUTRITION_FAVOUR) shouldBe ScoringWeights.PLANNER.nutritionFavourPerBadge
        }

        @Test
        fun `AC4 - go-easy nutrients change the pick`() {
            val pick = pickOn(twoMains(goEasy = setOf(Nutrient.SODIUM)))
            pick.recipe.name shouldBe "B lentils"
            propose(twoMains(goEasy = setOf(Nutrient.SODIUM)), setOf(mon), setOf(mon)).sessions.single().candidates
                .single { it.recipe.name == "A bacon" }
                .scored.score.pointsFor(ScoreFactor.NUTRITION_GO_EASY) shouldBe ScoringWeights.PLANNER.nutritionGoEasyPerBadge
        }

        @Test
        fun `AC5 - no preferences give the same plan as no nutrition at all`() {
            val dates = days(mon, 4)
            val cook = setOf(mon, wed)
            propose(twoMains(), dates, cook) shouldBe propose(twoMains(withNutrition = false), dates, cook)
        }
    }

    @Nested
    inner class Ranking {

        @Test
        fun `batch-friendliness weighs more with the planner weights`() {
            val k = kitchen {
                recipe("A one-nighter", leftoversKeepDays = 1)
                recipe("B batch", leftoversKeepDays = 3)
            }
            val proposal = propose(k, setOf(mon), setOf(mon))

            val candidates = proposal.sessions.single().candidates
            candidates.map { it.recipe.name } shouldContainExactly listOf("B batch", "A one-nighter")
            candidates[0].scored.score.pointsFor(ScoreFactor.BATCH_FRIENDLY) shouldBe ScoringWeights.PLANNER.batchFriendly
            (ScoringWeights.PLANNER.batchFriendly > ScoringWeights.DEFAULT.batchFriendly) shouldBe true
        }

        @Test
        fun `every main is a candidate, sides are not`() {
            val k = kitchen {
                recipe("Stew")
                recipe("Rice", type = RecipeType.SIDE)
                recipe("Curry")
            }
            val proposal = propose(k, setOf(mon), setOf(mon))

            proposal.sessions.single().candidates.map { it.recipe.name } shouldContainExactly listOf("Curry", "Stew")
        }

        @Test
        fun `custom weights are used`() {
            val k = kitchen {
                recipe("A one-nighter", leftoversKeepDays = 1)
                recipe("B batch", leftoversKeepDays = 3)
            }
            val proposal = propose(k, setOf(mon), setOf(mon), weights = ScoringWeights(batchFriendly = 0.0))

            proposal.sessions.single().pick!!.recipe.name shouldBe "A one-nighter"
        }

        @Test
        fun `with no mains there's nothing to propose`() {
            val k = kitchen { recipe("Rice", type = RecipeType.SIDE) }
            val proposal = propose(k, days(mon, 2), setOf(mon))

            proposal.sessions.single().status shouldBe SessionStatus.NO_CANDIDATE
            proposal.sessions.single().pick shouldBe null
            proposal.gaps shouldContainExactly listOf(slot(mon, LUNCH), slot(mon, DINNER), slot(tue, LUNCH), slot(tue, DINNER))
        }

        @Test
        fun `the same inputs give the same proposal`() {
            val k = kitchen {
                val beef = ingredient("Beef")
                stock(beef, 800.0, useBy = wed)
                recipe("Chili", servings = 4) { line(beef, 400.0, "g") }
                recipe("Stew", leftoversKeepDays = 2)
                recipe("Curry", leftoversKeepDays = 4)
            }
            val dates = days(mon, 7)
            val cook = setOf(mon, wed, thu, mon.plusDays(5))

            propose(k, dates, cook) shouldBe propose(k, dates, cook)
        }
    }

    @Nested
    inner class Fixed {

        @Test
        fun `a fixed session is kept, reserves its stock and takes its slots`() {
            val k = kitchen {
                val beef = ingredient("Beef")
                stock(beef, 500.0)
                recipe("Chili", servings = 4) { line(beef, 500.0, "g") }
            }
            val chili = k.recipes.single()
            val fixed = FixedSession(mon, chili.id, portions = 4, leftovers = listOf(LeftoverSlot(tue, LUNCH, 1)))
            val proposal = propose(k, days(mon, 4), setOf(mon, wed), fixed = listOf(fixed))

            val monday = proposal.sessions[0]
            monday.status shouldBe SessionStatus.FIXED
            monday.pick!!.portions shouldBe 4
            monday.pick!!.scored.match.bucket shouldBe Bucket.READY
            monday.pick!!.leftovers shouldBe LeftoverFill(listOf(LeftoverSlot(tue, LUNCH, 1)), unassigned = 1)
            val wednesday = proposal.sessions[1].pick!!
            wednesday.scored.match.lines.single().status shouldBe LineStatus.Missing
            proposal.gaps shouldContainExactly listOf(slot(mon, LUNCH), slot(tue, DINNER), slot(wed, LUNCH))
        }

        @Test
        fun `a fixed session bounds the window of the session before it`() {
            val k = oneMain()
            val stew = k.recipes.single()
            val fixed = FixedSession(tue, stew.id, portions = 2, leftovers = emptyList())
            val proposal = propose(k, days(mon, 3), setOf(mon, tue), fixed = listOf(fixed))

            proposal.sessions[0].pick!!.leftovers.slots shouldContainExactly listOf(LeftoverSlot(tue, LUNCH, 1))
            proposal.sessions[1].pick!!.leftovers shouldBe LeftoverFill(emptyList(), 0)
        }

        @Test
        fun `a fixed session's sides reserve their stock`() {
            val k = kitchen {
                val beef = ingredient("Beef")
                val rice = ingredient("Rice")
                stock(beef, 1000.0)
                stock(rice, 200.0)
                recipe("Chili", servings = 2) { line(beef, 500.0, "g") }
                recipe("Rice", type = RecipeType.SIDE) { line(rice, 200.0, "g") }
                recipe("Rice bowl", servings = 2) { line(rice, 200.0, "g") }
            }
            val (chili, rice, bowl) = k.recipes
            val without = FixedSession(mon, chili.id, portions = 2, leftovers = emptyList())
            val withSide = without.copy(sides = listOf(rice.id))

            fun bowlOnWed(fixed: FixedSession) = propose(k, days(mon, 3), setOf(mon, wed), fixed = listOf(fixed))
                .sessions[1].candidates.single { it.recipe.id == bowl.id }.scored.match.bucket

            bowlOnWed(without) shouldBe Bucket.READY
            bowlOnWed(withSide) shouldBe Bucket.ALMOST
        }

        @Test
        fun `a candidate kept with sides keeps them`() {
            val k = oneMain()
            val pick = propose(k, days(mon, 2), setOf(mon)).sessions.single().pick!!
            pick.toFixed(mon, sides = listOf(9L)) shouldBe
                FixedSession(mon, pick.recipe.id, pick.portions, pick.leftovers.slots, sides = listOf(9L))
            pick.toFixed(mon).sides.shouldBeEmpty()
        }
    }

    @Nested
    inner class Validation {

        @Test
        fun `cook dinners must be planned days`() {
            shouldThrow<IllegalArgumentException> { WeekPlanRequest(setOf(mon), setOf(tue)) }
        }

        @Test
        fun `fixed sessions must be on cook dinners, one each`() {
            val fixed = FixedSession(tue, 1, 2, emptyList())
            shouldThrow<IllegalArgumentException> { WeekPlanRequest(setOf(mon, tue), setOf(mon), listOf(fixed)) }
            shouldThrow<IllegalArgumentException> {
                WeekPlanRequest(setOf(tue), setOf(tue), listOf(fixed, fixed.copy(recipeId = 2)))
            }
        }

        @Test
        fun `cook dinners must be from today on`() {
            val yesterday = mon.minusDays(1)
            shouldThrow<IllegalArgumentException> { propose(oneMain(), setOf(yesterday), setOf(yesterday)) }
        }

        @Test
        fun `a fixed session can't replace a dinner already on the plan`() {
            val k = kitchen {
                val stew = recipe("Stew")
                planned(stew, on = mon)
            }
            val fixed = FixedSession(mon, k.recipes.single().id, 2, emptyList())
            shouldThrow<IllegalArgumentException> { propose(k, setOf(mon), setOf(mon), fixed = listOf(fixed)) }
        }

        @Test
        fun `nothing to plan gives an empty proposal`() {
            val proposal = propose(oneMain(), emptySet(), emptySet())
            proposal.sessions.shouldBeEmpty()
            proposal.gaps.shouldBeEmpty()
        }
    }
}

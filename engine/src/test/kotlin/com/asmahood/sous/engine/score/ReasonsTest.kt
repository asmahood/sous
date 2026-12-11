package com.asmahood.sous.engine.score

import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.score.Reason.Drawback
import com.asmahood.sous.engine.score.Reason.Positive
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ReasonsTest {

    private val today = FIXTURE_TODAY

    /** Recipe [recipeId] of [k], matched for the dinner slot's portions on [date] and scored, with its reasons. */
    private fun reasons(k: KitchenSnapshot, recipeId: Long = 1, date: LocalDate = today, seasoningId: Long? = null): Reasons {
        val simulation = PlanSimulator.simulate(k)
        val portions = k.portionsFor(date, MealType.DINNER)
        val match = Matcher.match(k, simulation, recipeId, portions, seasoningId = seasoningId)!!
        val score = Scorer.score(match, k, simulation, date, MealType.DINNER)
        return Reasons.of(ScoredRecipe(match, score), k, date)
    }

    /**
     * Lentils (high in fibre and iron) with bacon (high in sodium), the user
     * favouring [favour] and going easy on [goEasy].
     */
    private fun lentilsAndBacon(favour: Set<Nutrient> = emptySet(), goEasy: Set<Nutrient> = emptySet()) = kitchen {
        val lentils = ingredient("Lentils")
        val bacon = ingredient("Bacon")
        nutrition(lentils, fibreG = 10.0, ironMg = 10.0)
        nutrition(bacon, sodiumMg = 2_000.0)
        stock(lentils, 400.0)
        stock(bacon, 400.0)
        recipe("Lentils and bacon") {
            line(lentils, 400.0, "g")
            line(bacon, 400.0, "g")
        }
        settings { copy(nutrition = nutrition.copy(favour = favour, goEasy = goEasy)) }
    }

    @Nested
    inner class Kinds {

        @Test
        fun `uses soon is one reason per ingredient with its soonest use-by and summed points`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 100.0, useBy = today.plusDays(2))
                stock(spinach, 100.0, useBy = today.plusDays(1))
                recipe("Saag") { line(spinach, 400.0, "g") }
            }
            // 400 g at 4 servings is 200 g for the 2 dinner portions: both batches in full.
            val usesSoon = reasons(k).all.filterIsInstance<Positive.UsesSoon>()
            usesSoon.size shouldBe 1
            usesSoon[0].ingredient.name shouldBe "Spinach"
            usesSoon[0].useBy shouldBe today.plusDays(1)
            // Due tomorrow: 30 x 1.5; due in two days: 30.
            usesSoon[0].points shouldBe 75.0
        }

        @Test
        fun `food that isn't due soon gives no uses-soon reason`() {
            val k = kitchen {
                val rice = ingredient("Rice")
                stock(rice, 500.0, useBy = today.plusDays(30))
                recipe("Rice bowl") { line(rice, 200.0, "g") }
            }
            reasons(k).all.filterIsInstance<Positive.UsesSoon>().shouldBeEmpty()
        }

        @Test
        fun `not made in counts whole weeks since the last cook`() {
            val k = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today.minusDays(37))
            }
            reasons(k).all shouldContainExactly listOf(Positive.NotMadeIn(weeks = 5, points = 5.0), Positive.Quick(30))
        }

        @Test
        fun `quick is prep plus cook at 30 minutes or less`() {
            val k = kitchen {
                recipe("Salad", prepMinutes = 15, cookMinutes = null)
                recipe("Stir fry", prepMinutes = 10, cookMinutes = 21)
                recipe("Mystery", prepMinutes = null, cookMinutes = null)
            }
            reasons(k, recipeId = 1).all.filterIsInstance<Positive.Quick>() shouldBe listOf(Positive.Quick(15))
            reasons(k, recipeId = 2).all.filterIsInstance<Positive.Quick>().shouldBeEmpty()
            reasons(k, recipeId = 3).all.filterIsInstance<Positive.Quick>().shouldBeEmpty()
        }

        @Test
        fun `covers days is servings over the slot's portions`() {
            val k = kitchen { recipe("Big chili", servings = 7, leftoversKeepDays = 3) }
            reasons(k).all.filterIsInstance<Positive.CoversDays>() shouldBe
                listOf(Positive.CoversDays(portions = 7, days = 3, points = 10.0))
        }

        @Test
        fun `rated up only when the latest rating is up`() {
            val k = kitchen {
                val up = recipe("Tacos")
                val down = recipe("Liver")
                cooked(up, on = today.minusDays(40), rating = Rating.UP)
                cooked(down, on = today.minusDays(40), rating = Rating.DOWN)
            }
            reasons(k, recipeId = 1).all.filterIsInstance<Positive.RatedUp>() shouldBe listOf(Positive.RatedUp(15.0))
            reasons(k, recipeId = 2).all.filterIsInstance<Positive.RatedUp>().shouldBeEmpty()
        }

        @Test
        fun `never tried for a recipe never cooked`() {
            val k = kitchen { recipe("New thing") }
            reasons(k).all shouldContainExactly listOf(Positive.NeverTried(8.0), Positive.Quick(30))
        }

        @Test
        fun `made recently gives the days since the last cook`() {
            val k = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today.minusDays(4))
            }
            val made = reasons(k).drawbacks.single()
            made.shouldBeInstanceOf<Drawback.MadeRecently>()
            made.days shouldBe 4
            made.points shouldBe (-40.0 * 10 / 14 plusOrMinus 1e-9)
        }

        @Test
        fun `over time gives the total minutes`() {
            val k = kitchen { recipe("Braise", prepMinutes = 30, cookMinutes = 60) }
            reasons(k).drawbacks shouldBe listOf(Drawback.OverTime(minutes = 90, points = -25.0))
        }

        @Test
        fun `over time with only a cook time`() {
            val k = kitchen { recipe("Roast", prepMinutes = null, cookMinutes = 50) }
            reasons(k).drawbacks shouldBe listOf(Drawback.OverTime(minutes = 50, points = -25.0))
        }

        @Test
        fun `thaw needed tonight only`() {
            val k = kitchen {
                val beef = ingredient("Ground beef")
                stock(beef, 500.0, location = Location.FREEZER, frozenOn = today)
                recipe("Chili") { line(beef, 500.0, "g") }
            }
            reasons(k).drawbacks shouldBe listOf(Drawback.ThawNeeded(-20.0))
            reasons(k, date = today.plusDays(1)).drawbacks.shouldBeEmpty()
        }

        @Test
        fun `marinade won't fit tonight only`() {
            val k = kitchen {
                recipe("Jerk chicken", seasoning = Seasoning.MARINATED)
                recipe("Jerk marinade", type = RecipeType.MARINADE, marinateMinHours = 4.0)
            }
            reasons(k, seasoningId = 2).drawbacks shouldBe listOf(Drawback.MarinadeWontFit(-30.0))
            reasons(k, date = today.plusDays(1), seasoningId = 2).drawbacks.shouldBeEmpty()
        }

        @Test
        fun `a favoured badge is high in, a go-easy badge a caution`() {
            reasons(lentilsAndBacon(favour = setOf(Nutrient.FIBRE), goEasy = setOf(Nutrient.SODIUM))).all shouldContainExactly listOf(
                Positive.HighIn(Nutrient.FIBRE, 10.0),
                Positive.NeverTried(8.0),
                Positive.Quick(30),
                Drawback.HighInCaution(Nutrient.SODIUM, -10.0),
            )
        }

        @Test
        fun `badges the user has no preference on give no reason`() {
            reasons(lentilsAndBacon()).all shouldContainExactly listOf(Positive.NeverTried(8.0), Positive.Quick(30))
            reasons(lentilsAndBacon(favour = setOf(Nutrient.CALCIUM), goEasy = setOf(Nutrient.SUGARS))).all shouldContainExactly
                listOf(Positive.NeverTried(8.0), Positive.Quick(30))
        }

        @Test
        fun `missing ingredients and repeats give no reason`() {
            val k = kitchen {
                val beef = ingredient("Ground beef")
                recipe("Chili") { line(beef, 500.0, "g") }
            }
            reasons(k).all shouldContainExactly listOf(Positive.NeverTried(8.0), Positive.Quick(30))
        }
    }

    @Nested
    inner class Ordering {

        @Test
        fun `positives by points then drawbacks worst first`() {
            val k = kitchen {
                val beef = ingredient("Ground beef")
                val spinach = ingredient("Spinach")
                stock(beef, 500.0, location = Location.FREEZER, frozenOn = today)
                stock(spinach, 200.0, useBy = today.plusDays(1))
                recipe("Big braise", servings = 6, prepMinutes = 30, cookMinutes = 60, leftoversKeepDays = 3) {
                    line(beef, 500.0, "g")
                    line(spinach, 200.0, "g")
                }
            }
            val all = reasons(k).all
            all.map { it::class } shouldContainExactly listOf(
                Positive.UsesSoon::class,
                Positive.CoversDays::class,
                Positive.NeverTried::class,
                Drawback.OverTime::class,
                Drawback.ThawNeeded::class,
            )
        }

        @Test
        fun `ties keep the kind order, then ingredient name`() {
            val k = kitchen {
                val basil = ingredient("Basil")
                val arugula = ingredient("Arugula")
                stock(basil, 50.0, useBy = today.plusDays(2))
                stock(arugula, 50.0, useBy = today.plusDays(2))
                recipe("Pesto", servings = 4, leftoversKeepDays = 3) {
                    line(basil, 50.0, "g")
                    line(arugula, 50.0, "g")
                }
            }
            // Both greens score 30 x the share used at 2 of 4 servings; batch-friendly and never tried follow.
            val names = reasons(k).positives.filterIsInstance<Positive.UsesSoon>().map { it.ingredient.name }
            names shouldContainExactly listOf("Arugula", "Basil")
        }

        @Test
        fun `nutrition reasons tie in badge order`() {
            // Iron is picked first, but fibre comes first among the badges.
            val positives = reasons(lentilsAndBacon(favour = linkedSetOf(Nutrient.IRON, Nutrient.FIBRE))).positives
            positives.filterIsInstance<Positive.HighIn>().map { it.nutrient } shouldContainExactly listOf(Nutrient.FIBRE, Nutrient.IRON)
        }

        @Test
        fun `no reasons gives an empty top`() {
            val reasons = Reasons(emptyList())
            reasons.all.shouldBeEmpty()
            reasons.top().shouldBeEmpty()
        }
    }

    @Nested
    inner class Top {

        @Test
        fun `at most three positives, strongest first`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 200.0, useBy = today.plusDays(1))
                recipe("Big saag", servings = 6, leftoversKeepDays = 3) { line(spinach, 200.0, "g") }
            }
            val r = reasons(k)
            r.positives.size shouldBe 4
            r.top().map { it::class } shouldContainExactly listOf(
                Positive.UsesSoon::class,
                Positive.CoversDays::class,
                Positive.NeverTried::class,
            )
        }

        @Test
        fun `quick fills in when there are fewer scored positives`() {
            val k = kitchen { recipe("Salad", prepMinutes = 15, cookMinutes = 0) }
            reasons(k).top() shouldContainExactly listOf(Positive.NeverTried(8.0), Positive.Quick(15))
        }

        @Test
        fun `significant drawbacks show after the positives`() {
            val k = kitchen {
                val beef = ingredient("Ground beef")
                stock(beef, 500.0, location = Location.FREEZER, frozenOn = today)
                recipe("Braise", prepMinutes = 30, cookMinutes = 60) { line(beef, 500.0, "g") }
            }
            reasons(k).top() shouldContainExactly listOf(
                Positive.NeverTried(8.0),
                Drawback.OverTime(90, -25.0),
                Drawback.ThawNeeded(-20.0),
            )
        }

        @Test
        fun `a high in badge counts among the strongest positives and a caution shows, as it explains the lower rank`() {
            val k = lentilsAndBacon(favour = setOf(Nutrient.FIBRE, Nutrient.IRON), goEasy = setOf(Nutrient.SODIUM))
            reasons(k).top() shouldContainExactly listOf(
                Positive.HighIn(Nutrient.FIBRE, 10.0),
                Positive.HighIn(Nutrient.IRON, 10.0),
                Positive.NeverTried(8.0),
                Drawback.HighInCaution(Nutrient.SODIUM, -10.0),
            )
        }

        @Test
        fun `made recently drops out of top once it fades below 10 points`() {
            val k = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today.minusDays(4))
                val stew = recipe("Stew")
                cooked(stew, on = today.minusDays(12))
            }
            reasons(k, recipeId = 1).top().filterIsInstance<Drawback.MadeRecently>().size shouldBe 1
            val faded = reasons(k, recipeId = 2)
            faded.drawbacks.filterIsInstance<Drawback.MadeRecently>().single().days shouldBe 12
            faded.top().filterIsInstance<Drawback.MadeRecently>().shouldBeEmpty()
        }
    }
}

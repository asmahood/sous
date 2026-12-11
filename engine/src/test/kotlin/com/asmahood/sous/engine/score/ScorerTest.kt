package com.asmahood.sous.engine.score

import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ScorerTest {

    private val today = FIXTURE_TODAY

    /** Monday 2026-12-07 is today; this is the Saturday after, a weekend day with no cook-time limit. */
    private val saturday = today.plusDays(5)

    /**
     * Recipe [recipeId] of [k] at its own 4 servings, with rub or marinade [seasoningId] if set,
     * scored for the [mealType] slot on [date].
     */
    private fun score(
        k: KitchenSnapshot,
        recipeId: Long = 1,
        date: LocalDate = today,
        mealType: MealType = MealType.DINNER,
        weights: ScoringWeights = ScoringWeights.DEFAULT,
        seasoningId: Long? = null,
    ): Score {
        val simulation = PlanSimulator.simulate(k)
        val match: RecipeMatch = Matcher.match(k, simulation, recipeId, portions = 4, seasoningId = seasoningId)!!
        return Scorer.score(match, k, simulation, date, mealType, weights)
    }

    private fun Score.points(factor: ScoreFactor): Double = pointsFor(factor)

    @Nested
    inner class UseSoon {

        @Test
        fun `a batch due tomorrow used in full scores 30 times 1_5`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 200.0, useBy = today.plusDays(1))
                recipe("Saag") { line(spinach, 200.0, "g") }
            }
            val s = score(k)
            s.points(ScoreFactor.USE_SOON) shouldBe 45.0
            s.useSoon shouldBe listOf(
                UseSoonUse(batchId = 1, ingredientId = 1, useBy = today.plusDays(1), share = 1.0, dueSoon = true, points = 45.0),
            )
        }

        @Test
        fun `a batch due today is due soon`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 200.0, useBy = today)
                recipe("Saag") { line(spinach, 200.0, "g") }
            }
            score(k).useSoon.single().dueSoon shouldBe true
        }

        @Test
        fun `a batch due in two days used by half scores 30 times 0_5`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 400.0, useBy = today.plusDays(2))
                recipe("Saag") { line(spinach, 200.0, "g") }
            }
            val s = score(k)
            s.points(ScoreFactor.USE_SOON) shouldBe 15.0
            s.useSoon.single().dueSoon shouldBe false
            s.useSoon.single().share shouldBe 0.5
        }

        @Test
        fun `a batch that isn't due soon scores nothing`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 200.0, useBy = today.plusDays(3))
                recipe("Saag") { line(spinach, 200.0, "g") }
            }
            val s = score(k)
            s.points(ScoreFactor.USE_SOON) shouldBe 0.0
            s.useSoon.shouldBeEmpty()
            s.breakdown.map { it.factor } shouldBe listOf(ScoreFactor.NEVER_COOKED)
        }

        @Test
        fun `the share is of what isn't reserved for planned meals`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 1000.0, useBy = today.plusDays(2))
                recipe("Saag") { line(spinach, 250.0, "g") }
                val soup = recipe("Spinach soup", servings = 2) { line(spinach, 500.0, "g") }
                planned(soup, on = today.plusDays(1))
            }
            score(k).useSoon.single().share shouldBe 0.5
        }

        @Test
        fun `a batch fully reserved for planned meals isn't drawn on`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 500.0, useBy = today.plusDays(2))
                recipe("Saag") { line(spinach, 250.0, "g") }
                val soup = recipe("Spinach soup", servings = 2) { line(spinach, 500.0, "g") }
                planned(soup, on = today.plusDays(1))
            }
            score(k).useSoon.shouldBeEmpty()
        }

        @Test
        fun `unfrozen stock is drawn before frozen`() {
            val k = kitchen {
                val beef = ingredient("Ground beef")
                stock(beef, 300.0, useBy = today.plusDays(7))
                stock(beef, 300.0, useBy = today.plusDays(1), location = Location.FREEZER, frozenOn = today)
                recipe("Chili") { line(beef, 300.0, "g") }
            }
            score(k).useSoon.shouldBeEmpty()
        }

        @Test
        fun `the soonest batch is drawn first and each use-soon batch counts`() {
            val k = kitchen {
                val beef = ingredient("Ground beef")
                stock(beef, 300.0, useBy = today.plusDays(2))
                stock(beef, 300.0, useBy = today.plusDays(1))
                stock(beef, 300.0, useBy = null)
                recipe("Chili") { line(beef, 400.0, "g") }
            }
            val s = score(k)
            s.useSoon.map { it.batchId to it.share } shouldBe listOf(1L to (1.0 / 3), 2L to 1.0)
            s.points(ScoreFactor.USE_SOON) shouldBe (10.0 + 45.0 plusOrMinus 1e-9)
        }

        @Test
        fun `expired batches aren't drawn on`() {
            val k = kitchen {
                val beef = ingredient("Ground beef")
                stock(beef, 300.0, useBy = today.minusDays(1))
                stock(beef, 300.0, useBy = today.plusDays(7))
                recipe("Chili") { line(beef, 300.0, "g") }
            }
            score(k).useSoon.shouldBeEmpty()
        }

        @Test
        fun `lines of one ingredient add up, capped at the whole batch`() {
            val k = kitchen {
                val onion = ingredient("Onion")
                stock(onion, 300.0, useBy = today.plusDays(2))
                recipe("Soup") {
                    line(onion, 200.0, "g")
                    line(onion, 200.0, "g")
                }
            }
            score(k).useSoon.single().share shouldBe 1.0
        }

        @Test
        fun `an optional line counts too`() {
            val k = kitchen {
                val cilantro = ingredient("Cilantro")
                stock(cilantro, 20.0, useBy = today.plusDays(2))
                recipe("Tacos") { line(cilantro, 10.0, "g", optional = true) }
            }
            score(k).useSoon.single().share shouldBe 0.5
        }

        @Test
        fun `a to-taste line credits the unknown share`() {
            val k = kitchen {
                val cilantro = ingredient("Cilantro")
                stock(cilantro, 20.0, useBy = today.plusDays(2))
                recipe("Tacos") { line(cilantro) }
            }
            val s = score(k)
            s.useSoon.single().share shouldBe 0.5
            s.points(ScoreFactor.USE_SOON) shouldBe 15.0
        }

        @Test
        fun `an unconverted line credits the unknown share`() {
            val k = kitchen {
                val cilantro = ingredient("Cilantro")
                stock(cilantro, 20.0, useBy = today.plusDays(2))
                recipe("Tacos") { line(cilantro, 1.0, "bunch") }
            }
            score(k).useSoon.single().share shouldBe 0.5
        }

        @Test
        fun `a measured line that uses more than the unknown share keeps its own share`() {
            val k = kitchen {
                val cilantro = ingredient("Cilantro")
                stock(cilantro, 20.0, useBy = today.plusDays(2))
                recipe("Tacos") {
                    line(cilantro, 20.0, "g")
                    line(cilantro)
                }
            }
            score(k).useSoon.single().share shouldBe 1.0
        }

        @Test
        fun `a level-tracked use-soon batch credits the unknown share`() {
            val k = kitchen {
                val cream = ingredient("Cream", trackingMode = TrackingMode.LEVEL)
                stock(cream, level = Level.LOW, useBy = today.plusDays(1))
                recipe("Pasta") { line(cream, 100.0, "ml") }
            }
            score(k).points(ScoreFactor.USE_SOON) shouldBe 22.5
        }

        @Test
        fun `an out or expired level batch credits nothing`() {
            val k = kitchen {
                val cream = ingredient("Cream", trackingMode = TrackingMode.LEVEL)
                stock(cream, level = Level.OUT, useBy = today.plusDays(1))
                stock(cream, level = Level.FULL, useBy = today.minusDays(1))
                recipe("Pasta") { line(cream, 100.0, "ml") }
            }
            score(k).useSoon.shouldBeEmpty()
        }

        @Test
        fun `the weights set the points`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 200.0, useBy = today.plusDays(1))
                recipe("Saag") { line(spinach, 200.0, "g") }
            }
            val weights = ScoringWeights(useSoonPerBatch = 10.0, useSoonDueSoonMultiplier = 2.0, useSoonDueSoonDays = 0)
            score(k, weights = weights).points(ScoreFactor.USE_SOON) shouldBe 10.0
        }
    }

    @Nested
    inner class Shopping {

        @Test
        fun `each missing ingredient costs 15, however many lines it has`() {
            val k = kitchen {
                val beef = ingredient("Ground beef")
                val beans = ingredient("Kidney beans")
                val cumin = ingredient("Cumin")
                stock(cumin, 10.0)
                recipe("Chili") {
                    line(beef, 400.0, "g")
                    line(beef, 100.0, "g")
                    line(beans, 400.0, "g")
                    line(cumin, 5.0, "g")
                }
            }
            score(k).points(ScoreFactor.MISSING) shouldBe -30.0
        }

        @Test
        fun `a missing optional line costs nothing`() {
            val k = kitchen {
                val cilantro = ingredient("Cilantro")
                recipe("Tacos") { line(cilantro, 10.0, "g", optional = true) }
            }
            score(k).points(ScoreFactor.MISSING) shouldBe 0.0
        }

        @Test
        fun `each slightly short required line costs 3`() {
            val k = kitchen {
                val beef = ingredient("Ground beef")
                val rice = ingredient("Rice")
                val cilantro = ingredient("Cilantro")
                stock(beef, 700.0)
                stock(rice, 180.0)
                stock(cilantro, 9.0)
                recipe("Bowl") {
                    line(beef, 800.0, "g")
                    line(rice, 200.0, "g")
                    line(cilantro, 10.0, "g", optional = true)
                }
            }
            score(k).points(ScoreFactor.SLIGHTLY_SHORT) shouldBe -6.0
        }
    }

    @Nested
    inner class History {

        @Test
        fun `cooked today costs the full 40`() {
            val k = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today, mealType = MealType.LUNCH)
            }
            val s = score(k)
            s.points(ScoreFactor.RECENTLY_COOKED) shouldBe -40.0
            s.points(ScoreFactor.NEVER_COOKED) shouldBe 0.0
        }

        @Test
        fun `the recency penalty fades over 14 days`() {
            fun cookedDaysAgo(days: Long) = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today.minusDays(days))
            }
            score(cookedDaysAgo(7)).points(ScoreFactor.RECENTLY_COOKED) shouldBe -20.0
            score(cookedDaysAgo(13)).points(ScoreFactor.RECENTLY_COOKED) shouldBe (-40.0 / 14 plusOrMinus 1e-9)
            score(cookedDaysAgo(14)).points(ScoreFactor.RECENTLY_COOKED) shouldBe 0.0
        }

        @Test
        fun `recency counts days to the date scored`() {
            val k = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today)
            }
            score(k, date = today.plusDays(7)).points(ScoreFactor.RECENTLY_COOKED) shouldBe -20.0
        }

        @Test
        fun `a cook after the date scored counts as the same day`() {
            val k = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today)
            }
            score(k, date = today.minusDays(2)).points(ScoreFactor.RECENTLY_COOKED) shouldBe -40.0
        }

        @Test
        fun `a recipe never cooked gets 8`() {
            val k = kitchen { recipe("Chili") }
            val s = score(k)
            s.points(ScoreFactor.NEVER_COOKED) shouldBe 8.0
            s.points(ScoreFactor.NOT_COOKED_LATELY) shouldBe 0.0
            s.points(ScoreFactor.RECENTLY_COOKED) shouldBe 0.0
        }

        @Test
        fun `not cooked in 30 days or more gets 5`() {
            fun cookedDaysAgo(days: Long) = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today.minusDays(days))
            }
            score(cookedDaysAgo(30)).points(ScoreFactor.NOT_COOKED_LATELY) shouldBe 5.0
            score(cookedDaysAgo(29)).points(ScoreFactor.NOT_COOKED_LATELY) shouldBe 0.0
            score(cookedDaysAgo(29)).points(ScoreFactor.RECENTLY_COOKED) shouldBe 0.0
        }

        @Test
        fun `ratings score up 15, meh 0, down minus 50`() {
            fun rated(rating: Rating?) = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today.minusDays(20), rating = rating)
            }
            score(rated(Rating.UP)).points(ScoreFactor.RATING) shouldBe 15.0
            score(rated(Rating.MEH)).points(ScoreFactor.RATING) shouldBe 0.0
            score(rated(Rating.DOWN)).points(ScoreFactor.RATING) shouldBe -50.0
            score(rated(null)).points(ScoreFactor.RATING) shouldBe 0.0
        }

        @Test
        fun `the latest rating counts`() {
            val k = kitchen {
                val chili = recipe("Chili")
                cooked(chili, on = today.minusDays(40), rating = Rating.UP)
                cooked(chili, on = today.minusDays(20), rating = Rating.DOWN)
            }
            score(k).points(ScoreFactor.RATING) shouldBe -50.0
        }
    }

    @Nested
    inner class Variety {

        @Test
        fun `a meal of the same cuisine yesterday costs 10`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                recipe("Green curry", cuisines = listOf(thai))
                val padThai = recipe("Pad thai", cuisines = listOf(thai))
                cooked(padThai, on = today.minusDays(1))
            }
            score(k).points(ScoreFactor.CUISINE_REPEAT) shouldBe -10.0
        }

        @Test
        fun `cuisine repeats are capped at 20`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                recipe("Green curry", cuisines = listOf(thai))
                val padThai = recipe("Pad thai", cuisines = listOf(thai))
                cooked(padThai, on = today.minusDays(1))
                cooked(padThai, on = today.minusDays(3))
                planned(padThai, on = today.plusDays(2))
            }
            score(k).points(ScoreFactor.CUISINE_REPEAT) shouldBe -20.0
        }

        @Test
        fun `a meal four days ago is not recent`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                recipe("Green curry", cuisines = listOf(thai))
                val padThai = recipe("Pad thai", cuisines = listOf(thai))
                cooked(padThai, on = today.minusDays(4))
            }
            score(k).points(ScoreFactor.CUISINE_REPEAT) shouldBe 0.0
        }

        @Test
        fun `the lookback is from the date scored`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                recipe("Green curry", cuisines = listOf(thai))
                val padThai = recipe("Pad thai", cuisines = listOf(thai))
                cooked(padThai, on = today.minusDays(1))
            }
            score(k, date = today.plusDays(3)).points(ScoreFactor.CUISINE_REPEAT) shouldBe 0.0
        }

        @Test
        fun `meals planned in the next six days count, later ones don't`() {
            fun plannedIn(days: Long) = kitchen {
                val thai = cuisine("Thai")
                recipe("Green curry", cuisines = listOf(thai))
                val padThai = recipe("Pad thai", cuisines = listOf(thai))
                planned(padThai, on = today.plusDays(days))
            }
            score(plannedIn(6)).points(ScoreFactor.CUISINE_REPEAT) shouldBe -10.0
            score(plannedIn(7)).points(ScoreFactor.CUISINE_REPEAT) shouldBe 0.0
        }

        @Test
        fun `the slot being scored doesn't count against itself`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                val curry = recipe("Green curry", cuisines = listOf(thai), protein = Protein.CHICKEN)
                planned(curry, on = today)
            }
            score(k).breakdown.map { it.factor } shouldBe listOf(ScoreFactor.NEVER_COOKED)
            score(k, mealType = MealType.LUNCH).points(ScoreFactor.CUISINE_REPEAT) shouldBe -10.0
            score(k, mealType = MealType.LUNCH).points(ScoreFactor.PROTEIN_REPEAT) shouldBe -10.0
        }

        @Test
        fun `a cooked meal in the scored slot doesn't count either`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                recipe("Green curry", cuisines = listOf(thai))
                val padThai = recipe("Pad thai", cuisines = listOf(thai))
                cooked(padThai, on = today)
            }
            score(k).points(ScoreFactor.CUISINE_REPEAT) shouldBe 0.0
        }

        @Test
        fun `a side's cuisine counts`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                val italian = cuisine("Italian")
                recipe("Green curry", cuisines = listOf(thai))
                val steak = recipe("Steak", cuisines = listOf(italian))
                val salad = recipe("Som tam", cuisines = listOf(thai))
                cooked(steak, on = today.minusDays(1), sides = listOf(salad))
            }
            score(k).points(ScoreFactor.CUISINE_REPEAT) shouldBe -10.0
        }

        @Test
        fun `a different cuisine doesn't count`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                val italian = cuisine("Italian")
                recipe("Green curry", cuisines = listOf(thai))
                val pasta = recipe("Pasta", cuisines = listOf(italian))
                cooked(pasta, on = today.minusDays(1))
            }
            score(k).points(ScoreFactor.CUISINE_REPEAT) shouldBe 0.0
        }

        @Test
        fun `the same main protein costs 10 per meal, capped at 20`() {
            val k = kitchen {
                recipe("Roast chicken", protein = Protein.CHICKEN)
                val curry = recipe("Chicken curry", protein = Protein.CHICKEN)
                val stew = recipe("Beef stew", protein = Protein.BEEF)
                cooked(curry, on = today.minusDays(1))
                cooked(stew, on = today.minusDays(2))
                planned(curry, on = today.plusDays(1))
                planned(curry, on = today.plusDays(3))
            }
            val s = score(k)
            s.points(ScoreFactor.PROTEIN_REPEAT) shouldBe -20.0
            s.points(ScoreFactor.CUISINE_REPEAT) shouldBe 0.0
        }

        @Test
        fun `no main protein never repeats`() {
            val k = kitchen {
                recipe("Salad", protein = Protein.NONE)
                val soup = recipe("Soup", protein = Protein.NONE)
                cooked(soup, on = today.minusDays(1))
            }
            score(k).points(ScoreFactor.PROTEIN_REPEAT) shouldBe 0.0
        }

        @Test
        fun `a recipe with no protein but a cuisine still checks the cuisine`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                recipe("Som tam", cuisines = listOf(thai))
                val curry = recipe("Green curry", cuisines = listOf(thai), protein = Protein.CHICKEN)
                cooked(curry, on = today.minusDays(1))
            }
            val s = score(k)
            s.points(ScoreFactor.CUISINE_REPEAT) shouldBe -10.0
            s.points(ScoreFactor.PROTEIN_REPEAT) shouldBe 0.0
        }
    }

    @Nested
    inner class Time {

        @Test
        fun `over the weeknight limit costs 25`() {
            val k = kitchen { recipe("Braise", prepMinutes = 30, cookMinutes = 60) }
            score(k).points(ScoreFactor.OVER_TIME) shouldBe -25.0
        }

        @Test
        fun `exactly the limit is fine`() {
            val k = kitchen { recipe("Stir fry", prepMinutes = 15, cookMinutes = 30) }
            score(k).points(ScoreFactor.OVER_TIME) shouldBe 0.0
        }

        @Test
        fun `a day with no limit is fine`() {
            val k = kitchen { recipe("Braise", prepMinutes = 30, cookMinutes = 60) }
            score(k, date = saturday).points(ScoreFactor.OVER_TIME) shouldBe 0.0
        }

        @Test
        fun `one missing time counts as zero`() {
            val k = kitchen { recipe("Braise", prepMinutes = null, cookMinutes = 90) }
            score(k).points(ScoreFactor.OVER_TIME) shouldBe -25.0
        }

        @Test
        fun `no times at all is unknown and fine`() {
            val k = kitchen { recipe("Mystery", prepMinutes = null, cookMinutes = null) }
            score(k).points(ScoreFactor.OVER_TIME) shouldBe 0.0
        }
    }

    @Nested
    inner class Batch {

        @Test
        fun `twice the slot's portions with leftovers that keep 2 days gets 10`() {
            val k = kitchen { recipe("Chili", servings = 4, leftoversKeepDays = 2) }
            score(k).points(ScoreFactor.BATCH_FRIENDLY) shouldBe 10.0
        }

        @Test
        fun `leftovers that keep 1 day don't count`() {
            val k = kitchen { recipe("Fish", servings = 4, leftoversKeepDays = 1) }
            score(k).points(ScoreFactor.BATCH_FRIENDLY) shouldBe 0.0
        }

        @Test
        fun `less than twice the slot's portions doesn't count`() {
            val k = kitchen { recipe("Chili", servings = 3, leftoversKeepDays = 3) }
            score(k).points(ScoreFactor.BATCH_FRIENDLY) shouldBe 0.0
        }

        @Test
        fun `no leftovers days doesn't count`() {
            val k = kitchen { recipe("Chili", servings = 8, leftoversKeepDays = null) }
            score(k).points(ScoreFactor.BATCH_FRIENDLY) shouldBe 0.0
        }

        @Test
        fun `the slot's portions come from the slot`() {
            val k = kitchen { recipe("Soup", servings = 2, leftoversKeepDays = 3) }
            score(k, mealType = MealType.LUNCH).points(ScoreFactor.BATCH_FRIENDLY) shouldBe 10.0
            score(k, mealType = MealType.DINNER).points(ScoreFactor.BATCH_FRIENDLY) shouldBe 0.0
        }
    }

    @Nested
    inner class Tonight {

        private val frozenBeef = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0, location = Location.FREEZER, frozenOn = today)
            recipe("Chili") { line(beef, 500.0, "g") }
        }

        private val marinated = kitchen {
            recipe("Jerk chicken", seasoning = Seasoning.MARINATED)
            recipe("Jerk marinade", type = RecipeType.MARINADE, marinateMinHours = 4.0)
        }

        @Test
        fun `thawing tonight costs 20`() {
            score(frozenBeef).points(ScoreFactor.THAW) shouldBe -20.0
        }

        @Test
        fun `thawing doesn't count for a later day`() {
            score(frozenBeef, date = today.plusDays(1)).points(ScoreFactor.THAW) shouldBe 0.0
        }

        @Test
        fun `a marinade that won't fit tonight costs 30`() {
            score(marinated, seasoningId = 2).points(ScoreFactor.MARINADE) shouldBe -30.0
        }

        @Test
        fun `a marinade doesn't count for a later day`() {
            score(marinated, date = today.plusDays(1), seasoningId = 2).points(ScoreFactor.MARINADE) shouldBe 0.0
        }
    }

    @Nested
    inner class Nutrition {

        /** Sets the nutrients to favour and go easy on. */
        private fun KitchenBuilder.prefer(favour: Set<Nutrient> = emptySet(), goEasy: Set<Nutrient> = emptySet()) =
            settings { copy(nutrition = nutrition.copy(favour = favour, goEasy = goEasy)) }

        /**
         * Lentils (High in fibre and iron) and bacon (caution for sodium and saturated fat), 400 g
         * of each over 4 servings, both in stock and not due soon.
         */
        private fun KitchenBuilder.lentilsAndBacon(): Recipe {
            val lentils = ingredient("Lentils")
            val bacon = ingredient("Bacon")
            nutrition(lentils, fibreG = 10.0, ironMg = 4.0)
            nutrition(bacon, sodiumMg = 2_000.0, satTransFatG = 15.0)
            stock(lentils, 400.0)
            stock(bacon, 400.0)
            return recipe("Lentils and bacon") {
                line(lentils, 400.0, "g")
                line(bacon, 400.0, "g")
            }
        }

        @Test
        fun `each favoured High in badge adds 10 and is named`() {
            val k = kitchen {
                lentilsAndBacon()
                prefer(favour = setOf(Nutrient.FIBRE, Nutrient.IRON, Nutrient.CALCIUM))
            }
            val s = score(k)
            s.points(ScoreFactor.NUTRITION_FAVOUR) shouldBe 20.0
            s.points(ScoreFactor.NUTRITION_GO_EASY) shouldBe 0.0
            s.nutrition shouldBe listOf(
                NutritionPoints(NutritionBadge.HIGH_FIBRE, 10.0),
                NutritionPoints(NutritionBadge.HIGH_IRON, 10.0),
            )
        }

        @Test
        fun `each go-easy caution badge costs 10 and is named`() {
            val k = kitchen {
                lentilsAndBacon()
                prefer(goEasy = setOf(Nutrient.SODIUM, Nutrient.SAT_TRANS_FAT, Nutrient.SUGARS))
            }
            val s = score(k)
            s.points(ScoreFactor.NUTRITION_GO_EASY) shouldBe -20.0
            s.points(ScoreFactor.NUTRITION_FAVOUR) shouldBe 0.0
            s.nutrition shouldBe listOf(
                NutritionPoints(NutritionBadge.CAUTION_SODIUM, -10.0),
                NutritionPoints(NutritionBadge.CAUTION_SAT_FAT, -10.0),
            )
        }

        @Test
        fun `favour and go easy are two factors, last in the breakdown`() {
            val k = kitchen {
                lentilsAndBacon()
                prefer(favour = setOf(Nutrient.FIBRE), goEasy = setOf(Nutrient.SODIUM))
            }
            val s = score(k)
            s.breakdown shouldBe listOf(
                FactorScore(ScoreFactor.NEVER_COOKED, 8.0),
                FactorScore(ScoreFactor.NUTRITION_FAVOUR, 10.0),
                FactorScore(ScoreFactor.NUTRITION_GO_EASY, -10.0),
            )
            s.total shouldBe 8.0
            s.nutrition shouldBe listOf(
                NutritionPoints(NutritionBadge.HIGH_FIBRE, 10.0),
                NutritionPoints(NutritionBadge.CAUTION_SODIUM, -10.0),
            )
        }

        @Test
        fun `favour only matches High in badges and go easy only cautions`() {
            val k = kitchen {
                lentilsAndBacon()
                prefer(favour = setOf(Nutrient.SODIUM, Nutrient.SAT_TRANS_FAT), goEasy = setOf(Nutrient.FIBRE, Nutrient.IRON))
            }
            val s = score(k)
            s.nutrition.shouldBeEmpty()
            s.breakdown shouldBe listOf(FactorScore(ScoreFactor.NEVER_COOKED, 8.0))
        }

        @Test
        fun `with no preferences badges score nothing`() {
            val k = kitchen { lentilsAndBacon() }
            k.nutritionOf(1)!!.badges.size shouldBe 4
            val s = score(k)
            s.nutrition.shouldBeEmpty()
            s.breakdown shouldBe listOf(FactorScore(ScoreFactor.NEVER_COOKED, 8.0))
        }

        @Test
        fun `the weights set the points, and zero leaves the factor out`() {
            val k = kitchen {
                lentilsAndBacon()
                prefer(favour = setOf(Nutrient.FIBRE), goEasy = setOf(Nutrient.SODIUM))
            }
            val custom = score(k, weights = ScoringWeights(nutritionFavourPerBadge = 5.0, nutritionGoEasyPerBadge = -7.0))
            custom.points(ScoreFactor.NUTRITION_FAVOUR) shouldBe 5.0
            custom.points(ScoreFactor.NUTRITION_GO_EASY) shouldBe -7.0
            val zero = score(k, weights = ScoringWeights(nutritionFavourPerBadge = 0.0, nutritionGoEasyPerBadge = 0.0))
            zero.nutrition.shouldBeEmpty()
            zero.breakdown shouldBe listOf(FactorScore(ScoreFactor.NEVER_COOKED, 8.0))
        }

        @Test
        fun `both weight presets carry the nutrition points`() {
            listOf(ScoringWeights.DEFAULT, ScoringWeights.PLANNER).forEach {
                it.nutritionFavourPerBadge shouldBe 10.0
                it.nutritionGoEasyPerBadge shouldBe -10.0
            }
        }

        @Test
        fun `a rub or marinade's nutrition isn't counted`() {
            val k = kitchen {
                val chicken = ingredient("Chicken")
                val salt = ingredient("Salt")
                nutrition(chicken, sodiumMg = 70.0)
                nutrition(salt, sodiumMg = 38_000.0)
                stock(chicken, 400.0)
                stock(salt, 100.0)
                recipe("Roast chicken", seasoning = Seasoning.RUBBED) { line(chicken, 400.0, "g") }
                recipe("Salt rub", type = RecipeType.SPICE_RUB) { line(salt, 40.0, "g") }
                prefer(goEasy = setOf(Nutrient.SODIUM))
            }
            k.nutritionOf(1, seasoningId = 2)!!.badges shouldBe listOf(NutritionBadge.CAUTION_SODIUM)
            val s = score(k, seasoningId = 2)
            s.points(ScoreFactor.NUTRITION_GO_EASY) shouldBe 0.0
            s.nutrition.shouldBeEmpty()
        }

        @Test
        fun `AC6 - a nutrient that wasn't counted never costs points`() {
            val k = kitchen {
                val chicken = ingredient("Chicken")
                val salt = ingredient("Salt")
                val soySauce = ingredient("Soy sauce")
                nutrition(chicken, sodiumMg = 70.0)
                stock(chicken, 400.0)
                stock(salt, 100.0)
                stock(soySauce, 500.0)
                recipe("Salty chicken") {
                    line(chicken, 400.0, "g")
                    line(salt, 40.0, "g")
                    line(soySauce)
                }
                prefer(goEasy = Nutrient.entries.toSet())
            }
            val nutrition = k.nutritionOf(1)!!
            nutrition.isIncomplete shouldBe true
            nutrition.badges.shouldBeEmpty()
            val s = score(k)
            s.points(ScoreFactor.NUTRITION_GO_EASY) shouldBe 0.0
            s.nutrition.shouldBeEmpty()
        }

        @Test
        fun `AC6 - with no nutrition data every preference scores as none`() {
            fun build(prefs: Boolean) = kitchen {
                val beef = ingredient("Ground beef")
                stock(beef, 500.0, useBy = today.plusDays(1))
                recipe("Chili") { line(beef, 400.0, "g") }
                if (prefs) prefer(favour = Nutrient.entries.toSet(), goEasy = Nutrient.entries.toSet())
            }
            score(build(prefs = true)) shouldBe score(build(prefs = false))
        }

        @Test
        fun `High in protein uses the snapshot's threshold`() {
            fun build(threshold: Int) = kitchen {
                val chicken = ingredient("Chicken")
                nutrition(chicken, proteinG = 25.0)
                stock(chicken, 400.0)
                recipe("Roast chicken") { line(chicken, 400.0, "g") }
                settings { copy(nutrition = nutrition.copy(favour = setOf(Nutrient.PROTEIN), proteinThresholdGrams = threshold)) }
            }
            score(build(threshold = 20)).nutrition shouldBe listOf(NutritionPoints(NutritionBadge.HIGH_PROTEIN, 10.0))
            score(build(threshold = 30)).nutrition.shouldBeEmpty()
        }
    }

    @Nested
    inner class Breakdown {

        @Test
        fun `the total is the sum of the factors, listed in factor order`() {
            val k = kitchen {
                val thai = cuisine("Thai")
                val spinach = ingredient("Spinach")
                val beef = ingredient("Ground beef")
                stock(spinach, 200.0, useBy = today.plusDays(1))
                recipe("Braise", prepMinutes = 30, cookMinutes = 60, cuisines = listOf(thai)) {
                    line(spinach, 200.0, "g")
                    line(beef, 500.0, "g")
                }
                val curry = recipe("Green curry", cuisines = listOf(thai))
                cooked(curry, on = today.minusDays(1))
            }
            val s = score(k)
            s.breakdown shouldBe listOf(
                FactorScore(ScoreFactor.USE_SOON, 45.0),
                FactorScore(ScoreFactor.MISSING, -15.0),
                FactorScore(ScoreFactor.CUISINE_REPEAT, -10.0),
                FactorScore(ScoreFactor.NEVER_COOKED, 8.0),
                FactorScore(ScoreFactor.OVER_TIME, -25.0),
            )
            s.total shouldBe 3.0
        }

        @Test
        fun `weights of zero leave the factor out`() {
            val k = kitchen { recipe("Chili") }
            val s = score(k, weights = ScoringWeights(neverCooked = 0.0))
            s.breakdown.shouldBeEmpty()
            s.total shouldBe 0.0
        }

        @Test
        fun `invalid weights are rejected`() {
            shouldThrow<IllegalArgumentException> { ScoringWeights(useSoonDueSoonDays = -1) }
            shouldThrow<IllegalArgumentException> { ScoringWeights(unknownShare = 1.5) }
            shouldThrow<IllegalArgumentException> { ScoringWeights(recentDays = 0) }
            shouldThrow<IllegalArgumentException> { ScoringWeights(repeatLookbackDays = -1) }
            shouldThrow<IllegalArgumentException> { ScoringWeights(repeatPlannedAheadDays = -1) }
            shouldThrow<IllegalArgumentException> { ScoringWeights(notCookedLatelyDays = 0) }
            shouldThrow<IllegalArgumentException> { ScoringWeights(batchYieldMultiple = 0) }
            shouldThrow<IllegalArgumentException> { ScoringWeights(batchMinKeepDays = -1) }
        }

        @Test
        fun `scoring the same snapshot twice gives the same score`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                stock(spinach, 300.0, useBy = today.plusDays(1))
                val saag = recipe("Saag") { line(spinach, 200.0, "g") }
                cooked(saag, on = today.minusDays(5), rating = Rating.UP)
            }
            score(k) shouldBe score(k)
        }
    }
}

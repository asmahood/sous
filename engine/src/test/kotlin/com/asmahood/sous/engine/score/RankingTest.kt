package com.asmahood.sous.engine.score

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.random.Random

/** Ranking within and across buckets (#31 AC1-AC8). */
class RankingTest {

    private val today = FIXTURE_TODAY

    /** Every recipe in [k] at its own 4 servings, scored for tonight's dinner and ranked. */
    private fun ranked(k: KitchenSnapshot, date: LocalDate = today): List<ScoredRecipe> {
        val simulation = PlanSimulator.simulate(k)
        val matches = k.recipes.map { Matcher.match(k, simulation, it.id, portions = 4)!! }
        return Scorer.scoreAll(matches, k, simulation, date, MealType.DINNER)
    }

    private fun names(list: List<ScoredRecipe>): List<String> = list.map { it.match.recipe.recipe.name }

    @Test
    fun `AC1 - a recipe using food that expires tomorrow ranks higher`() {
        val k = kitchen {
            val spinach = ingredient("Spinach")
            val kale = ingredient("Kale")
            stock(spinach, 200.0, useBy = today.plusDays(1))
            stock(kale, 200.0, useBy = today.plusDays(7))
            recipe("A kale soup") { line(kale, 200.0, "g") }
            recipe("Spinach soup") { line(spinach, 200.0, "g") }
        }
        names(ranked(k)) shouldBe listOf("Spinach soup", "A kale soup")
    }

    @Test
    fun `AC2 - the more recently cooked ranks lower`() {
        val k = kitchen {
            val a = recipe("A")
            val b = recipe("B")
            val c = recipe("C")
            cooked(a, on = today.minusDays(2))
            cooked(b, on = today.minusDays(10))
            cooked(c, on = today.minusDays(20))
        }
        names(ranked(k)) shouldBe listOf("C", "B", "A")
    }

    @Test
    fun `AC3 - repeating a recent cuisine or protein ranks lower`() {
        val k = kitchen {
            val thai = cuisine("Thai")
            val mexican = cuisine("Mexican")
            recipe("A curry", cuisines = listOf(thai), protein = Protein.CHICKEN)
            recipe("B tacos", cuisines = listOf(mexican), protein = Protein.BEEF)
            val padThai = recipe("Z pad thai", cuisines = listOf(thai), protein = Protein.CHICKEN)
            planned(padThai, on = today.plusDays(2))
        }
        // The curry repeats the planned pad thai's cuisine and protein; the pad thai repeats itself.
        names(ranked(k)) shouldBe listOf("B tacos", "A curry", "Z pad thai")
    }

    @Test
    fun `AC4 - a recipe over tonight's time limit ranks lower but is still shown`() {
        val k = kitchen {
            recipe("A braise", prepMinutes = 30, cookMinutes = 60)
            recipe("B stir fry", prepMinutes = 10, cookMinutes = 15)
        }
        names(ranked(k)) shouldBe listOf("B stir fry", "A braise")
        names(ranked(k, date = today.plusDays(5))) shouldBe listOf("A braise", "B stir fry")
    }

    @Test
    fun `AC5 - a batch-friendly recipe ranks higher`() {
        val k = kitchen {
            recipe("A fish", leftoversKeepDays = 1)
            recipe("B chili", leftoversKeepDays = 3)
        }
        names(ranked(k)) shouldBe listOf("B chili", "A fish")
    }

    @Test
    fun `AC6 - thumbs down ranks near the bottom, thumbs up higher`() {
        val k = kitchen {
            val down = recipe("A down")
            val meh = recipe("B meh")
            val up = recipe("C up")
            recipe("D new")
            cooked(down, on = today.minusDays(60), rating = Rating.DOWN)
            cooked(meh, on = today.minusDays(60), rating = Rating.MEH)
            cooked(up, on = today.minusDays(60), rating = Rating.UP)
        }
        names(ranked(k)) shouldBe listOf("C up", "D new", "B meh", "A down")
    }

    @Test
    fun `AC7 - a recipe never cooked gets a small boost`() {
        val k = kitchen {
            val old = recipe("A old")
            recipe("B new")
            cooked(old, on = today.minusDays(20))
        }
        names(ranked(k)) shouldBe listOf("B new", "A old")
    }

    @Test
    fun `the bucket comes before the score`() {
        val k = kitchen {
            val spinach = ingredient("Spinach")
            val beef = ingredient("Ground beef")
            stock(spinach, 200.0, useBy = today)
            val down = recipe("Plain rice")
            cooked(down, on = today.minusDays(1), rating = Rating.DOWN)
            recipe("Spinach beef") {
                line(spinach, 200.0, "g")
                line(beef, 500.0, "g")
            }
        }
        val list = ranked(k)
        names(list) shouldBe listOf("Plain rice", "Spinach beef")
        list.map { it.match.bucket } shouldBe listOf(Bucket.READY, Bucket.ALMOST)
        (list[1].score.total > list[0].score.total) shouldBe true
    }

    @Test
    fun `ties break by name ignoring case, then by name, then by id`() {
        val k = kitchen {
            recipe("banana bread")
            recipe("Cake")
            recipe("apple pie")
            recipe("Apple pie")
            recipe("Cake")
        }
        ranked(k).map { it.match.recipe.recipe.run { "$name#$id" } } shouldBe
            listOf("Apple pie#4", "apple pie#3", "banana bread#1", "Cake#2", "Cake#5")
    }

    @Test
    fun `AC8 - the same snapshot ranks the same way whatever the input order`() {
        val k = kitchen {
            val thai = cuisine("Thai")
            val spinach = ingredient("Spinach")
            val beef = ingredient("Ground beef")
            stock(spinach, 300.0, useBy = today.plusDays(1))
            stock(beef, 500.0)
            val curry = recipe("Curry", cuisines = listOf(thai), protein = Protein.BEEF) { line(beef, 400.0, "g") }
            recipe("Saag") { line(spinach, 200.0, "g") }
            recipe("Saag beef") {
                line(spinach, 100.0, "g")
                line(beef, 200.0, "g")
            }
            recipe("Steak", leftoversKeepDays = 3) { line(beef, 500.0, "g") }
            recipe("Pie") { line(ingredient("Flour"), 300.0, "g") }
            cooked(curry, on = today.minusDays(3), rating = Rating.UP)
        }
        val simulation = PlanSimulator.simulate(k)
        val scored = k.recipes.map { recipe ->
            val match = Matcher.match(k, simulation, recipe.id, portions = 4)!!
            ScoredRecipe(match, Scorer.score(match, k, simulation, today, MealType.DINNER))
        }
        val expected = Scorer.rank(scored)
        repeat(20) { seed ->
            Scorer.rank(scored.shuffled(Random(seed))) shouldBe expected
        }
        ranked(k) shouldBe expected
        ranked(k) shouldBe ranked(k)
    }
}

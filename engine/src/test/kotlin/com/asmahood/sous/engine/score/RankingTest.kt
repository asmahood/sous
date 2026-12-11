package com.asmahood.sous.engine.score

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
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

    /** Sets the nutrients to favour and go easy on. */
    private fun KitchenBuilder.prefer(favour: Set<Nutrient> = emptySet(), goEasy: Set<Nutrient> = emptySet()) =
        settings { copy(nutrition = nutrition.copy(favour = favour, goEasy = goEasy)) }

    /** "A bacon" (caution for sodium), "B plain" (no badges) and "C lentils" (High in fibre), all Ready. */
    private fun KitchenBuilder.threeSoups() {
        val bacon = ingredient("Bacon")
        val rice = ingredient("Rice")
        val lentils = ingredient("Lentils")
        nutrition(bacon, sodiumMg = 2_000.0)
        nutrition(rice, proteinG = 2.0)
        nutrition(lentils, fibreG = 10.0)
        listOf(bacon, rice, lentils).forEach { stock(it, 400.0) }
        recipe("A bacon") { line(bacon, 400.0, "g") }
        recipe("B plain") { line(rice, 400.0, "g") }
        recipe("C lentils") { line(lentils, 400.0, "g") }
    }

    @Test
    fun `nutrition AC2 - a favoured High in badge ranks higher`() {
        names(ranked(kitchen { threeSoups() })) shouldBe listOf("A bacon", "B plain", "C lentils")
        val list = ranked(kitchen { threeSoups(); prefer(favour = setOf(Nutrient.FIBRE)) })
        names(list) shouldBe listOf("C lentils", "A bacon", "B plain")
        list.first().score.total shouldBe 8.0 + 10.0
    }

    @Test
    fun `nutrition AC3 - a go-easy caution badge ranks lower`() {
        val list = ranked(kitchen { threeSoups(); prefer(goEasy = setOf(Nutrient.SODIUM)) })
        names(list) shouldBe listOf("B plain", "C lentils", "A bacon")
        list.last().score.total shouldBe 8.0 - 10.0
    }

    @Test
    fun `nutrition preferences never move a recipe out of its bucket`() {
        val k = kitchen {
            val rice = ingredient("Rice")
            val lentils = ingredient("Lentils")
            nutrition(lentils, fibreG = 10.0, ironMg = 4.0, calciumMg = 400.0, proteinG = 25.0)
            stock(rice, 400.0)
            recipe("Plain rice") { line(rice, 400.0, "g") }
            recipe("Lentil stew") { line(lentils, 400.0, "g") }
            prefer(favour = setOf(Nutrient.FIBRE, Nutrient.IRON, Nutrient.CALCIUM, Nutrient.PROTEIN))
        }
        val list = ranked(k)
        names(list) shouldBe listOf("Plain rice", "Lentil stew")
        list.map { it.match.bucket } shouldBe listOf(Bucket.READY, Bucket.ALMOST)
        (list[1].score.total > list[0].score.total) shouldBe true
    }

    /**
     * #69 AC5: kitchens like the ones above (every scoring factor), with and without badge-earning
     * nutrition on every ingredient. With no preferences the scores and the ranking
     * are identical; with preferences they're not, so the nutrition really earns badges.
     */
    @Test
    fun `nutrition AC5 - with no preferences rankings are identical to before`() {
        val fixtures: List<KitchenBuilder.() -> Unit> = listOf(
            {
                val spinach = ingredient("Spinach")
                val kale = ingredient("Kale")
                stock(spinach, 200.0, useBy = today.plusDays(1))
                stock(kale, 200.0, useBy = today.plusDays(7))
                recipe("A kale soup") { line(kale, 200.0, "g") }
                recipe("Spinach soup") { line(spinach, 200.0, "g") }
            },
            {
                val beef = ingredient("Ground beef")
                val a = recipe("A") { line(beef, 400.0, "g") }
                val b = recipe("B") { line(beef, 200.0, "g") }
                cooked(a, on = today.minusDays(2))
                cooked(b, on = today.minusDays(40), rating = Rating.UP)
            },
            {
                val thai = cuisine("Thai")
                val chicken = ingredient("Chicken")
                stock(chicken, 1_000.0)
                recipe("A curry", cuisines = listOf(thai), protein = Protein.CHICKEN) { line(chicken, 400.0, "g") }
                recipe("B tacos", protein = Protein.BEEF) { line(chicken, 100.0, "g") }
                val padThai = recipe("Z pad thai", cuisines = listOf(thai), protein = Protein.CHICKEN)
                planned(padThai, on = today.plusDays(2))
            },
            {
                val beans = ingredient("Beans")
                stock(beans, 1_000.0, location = Location.FREEZER, frozenOn = today)
                recipe("A braise", prepMinutes = 30, cookMinutes = 60, leftoversKeepDays = 3) { line(beans, 400.0, "g") }
                recipe("B stir fry", prepMinutes = 10, cookMinutes = 15, leftoversKeepDays = 1) { line(beans, 50.0, "g") }
            },
            {
                val salt = staple("Salt")
                val spinach = ingredient("Spinach")
                stock(salt)
                stock(spinach, 300.0, useBy = today.plusDays(2))
                val down = recipe("A down") { line(salt) }
                recipe("B short") {
                    line(spinach, 500.0, "g")
                    line(salt)
                }
                recipe("C missing") { line(ingredient("Flour"), 300.0, "g") }
                cooked(down, on = today.minusDays(60), rating = Rating.DOWN)
            },
        )
        var badges = 0
        var changed = 0
        fixtures.forEach { block ->
            val plain = kitchen(block = block)
            val rich = plain.copy(ingredientNutrition = plain.ingredients.map { everyBadge(it.id) })
            val preferring = rich.copy(
                settings = rich.settings.copy(
                    nutrition = rich.settings.nutrition.copy(favour = Nutrient.entries.toSet(), goEasy = Nutrient.entries.toSet()),
                ),
            )
            plain.ingredientNutrition.shouldBeEmpty()
            badges += rich.recipes.sumOf { rich.nutritionOf(it.id)!!.badges.size }
            listOf(today, today.plusDays(5)).forEach { date ->
                ranked(rich, date) shouldBe ranked(plain, date)
                if (ranked(preferring, date) != ranked(plain, date)) changed++
            }
        }
        (badges > 0) shouldBe true
        changed shouldBe fixtures.size * 2
    }

    /** Per 100 g: plenty of every badge nutrient, so recipes with counted lines earn badges. */
    private fun everyBadge(ingredientId: Long) = IngredientNutrition(
        ingredientId = ingredientId,
        proteinG = 30.0,
        fibreG = 10.0,
        ironMg = 5.0,
        calciumMg = 400.0,
        sodiumMg = 2_000.0,
        sugarsG = 40.0,
        satTransFatG = 15.0,
        source = NutritionSource.SEED,
    )
}

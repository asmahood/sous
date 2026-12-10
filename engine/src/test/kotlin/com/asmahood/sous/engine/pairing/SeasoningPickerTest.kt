package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** [SeasoningPicker] (#14 AC2, AC4; #38 AC1). */
class SeasoningPickerTest {

    private val today = FIXTURE_TODAY

    private fun options(
        k: KitchenSnapshot,
        base: Recipe,
        portions: Int = 4,
        suitsOnly: Boolean = true,
        forMealId: Long? = null,
    ) = SeasoningPicker.options(k, PlanSimulator.simulate(k), base.id, portions, suitsOnly, forMealId)

    private fun names(k: KitchenSnapshot, base: Recipe, suitsOnly: Boolean = true) =
        options(k, base, suitsOnly = suitsOnly).map { it.recipe.name }

    private fun defaultPick(k: KitchenSnapshot, base: Recipe) =
        SeasoningPicker.defaultPick(k, PlanSimulator.simulate(k), base.id, 4)

    private fun KitchenBuilder.rub(name: String, vararg suits: Protein, lines: KitchenBuilder.RecipeBuilder.() -> Unit = {}) =
        recipe(name, type = RecipeType.SPICE_RUB, suits = suits.toSet(), lines = lines)

    private fun KitchenBuilder.marinade(name: String, vararg suits: Protein) =
        recipe(name, type = RecipeType.MARINADE, suits = suits.toSet())

    private fun KitchenBuilder.chicken(seasoning: Seasoning = Seasoning.RUBBED, protein: Protein? = Protein.CHICKEN) =
        recipe("Roast chicken", protein = protein, seasoning = seasoning)

    // ---- Which options ----

    @Test
    fun `a rubbed base gets rubs and a marinated base gets marinades`() {
        lateinit var rubbed: Recipe
        lateinit var marinated: Recipe
        val k = kitchen {
            rubbed = chicken()
            marinated = recipe("Grilled chicken", protein = Protein.CHICKEN, seasoning = Seasoning.MARINATED)
            rub("Cajun rub")
            marinade("Lemon marinade")
            recipe("Rice", type = RecipeType.SIDE)
        }
        names(k, rubbed) shouldBe listOf("Cajun rub")
        names(k, marinated) shouldBe listOf("Lemon marinade")
    }

    @Test
    fun `a base that isn't rubbed or marinated, or doesn't exist, gets nothing`() {
        lateinit var plain: Recipe
        val k = kitchen {
            plain = chicken(seasoning = Seasoning.NONE)
            rub("Cajun rub")
        }
        options(k, plain).shouldBeEmpty()
        SeasoningPicker.options(k, PlanSimulator.simulate(k), baseId = 99, portions = 4).shouldBeEmpty()
        SeasoningPicker.defaultPick(k, PlanSimulator.simulate(k), baseId = 99, portions = 4).shouldBeNull()
    }

    @Test
    fun `portions must be positive`() {
        lateinit var base: Recipe
        val k = kitchen { base = chicken() }
        shouldThrow<IllegalArgumentException> { options(k, base, portions = 0) }
    }

    @Test
    fun `suits only offers rubs that suit the base's protein, and those that set no suits`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            rub("Cajun rub", Protein.CHICKEN, Protein.PORK)
            rub("Steak rub", Protein.BEEF)
            rub("House rub")
        }
        names(k, base) shouldBe listOf("Cajun rub", "House rub")
        names(k, base, suitsOnly = false) shouldBe listOf("Cajun rub", "House rub", "Steak rub")
    }

    @Test
    fun `a base without a main protein is offered every rub`() {
        lateinit var unset: Recipe
        lateinit var none: Recipe
        val k = kitchen {
            unset = chicken(protein = null)
            none = recipe("Roast roots", protein = Protein.NONE, seasoning = Seasoning.RUBBED)
            rub("Cajun rub", Protein.CHICKEN)
            rub("Steak rub", Protein.BEEF)
        }
        names(k, unset) shouldBe listOf("Cajun rub", "Steak rub")
        names(k, none) shouldBe listOf("Cajun rub", "Steak rub")
    }

    @Test
    fun `each option is the base and the rub matched together at the base's portions`() {
        lateinit var base: Recipe
        lateinit var cajun: Recipe
        val k = kitchen {
            val thighs = ingredient("Chicken thighs")
            val paprika = ingredient("Paprika")
            stock(thighs, 800.0)
            base = recipe("Roast chicken", seasoning = Seasoning.RUBBED) { line(thighs, 800.0, "g") }
            cajun = rub("Cajun rub") { line(paprika, 20.0, "g") }
        }
        val option = options(k, base, portions = 2).single()
        option.recipe shouldBe cajun
        option.match.recipe.recipe shouldBe base
        option.match.seasoning.shouldNotBeNull().recipe shouldBe cajun
        option.match.seasoning!!.portions shouldBe 2
        option.match.missing.map { it.name } shouldBe listOf("Paprika")
        option.pairingRating.shouldBeNull()
    }

    // ---- Order ----

    @Test
    fun `rated up, then untried, then meh, then rated down`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            val down = rub("A down")
            val meh = rub("B meh")
            rub("C untried")
            val up = rub("D up")
            val unrated = rub("E paired but unrated")
            cooked(base, on = today.minusDays(4), seasonings = listOf(down), seasoningRating = Rating.DOWN)
            cooked(base, on = today.minusDays(3), seasonings = listOf(meh), seasoningRating = Rating.MEH)
            cooked(base, on = today.minusDays(2), seasonings = listOf(up), seasoningRating = Rating.UP)
            cooked(base, on = today.minusDays(1), seasonings = listOf(unrated))
        }
        val options = options(k, base)
        options.map { it.recipe.name } shouldBe listOf("D up", "C untried", "E paired but unrated", "B meh", "A down")
        options.map { it.pairingRating } shouldBe listOf(Rating.UP, null, null, Rating.MEH, Rating.DOWN)
    }

    @Test
    fun `the latest rating of a pairing counts, and only with this base`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            val other = recipe("Pork chops", protein = Protein.PORK, seasoning = Seasoning.RUBBED)
            val cajun = rub("Cajun rub")
            rub("Jerk rub")
            cooked(base, on = today.minusDays(9), seasonings = listOf(cajun), seasoningRating = Rating.UP)
            cooked(base, on = today.minusDays(5), seasonings = listOf(cajun), seasoningRating = Rating.DOWN)
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun))
            cooked(other, on = today.minusDays(1), seasonings = listOf(cajun), seasoningRating = Rating.UP)
        }
        options(k, base).map { it.recipe.name to it.pairingRating } shouldBe
            listOf("Jerk rub" to null, "Cajun rub" to Rating.DOWN)
    }

    @Test
    fun `within a tier, readier first, a made-ahead batch first, then by name`() {
        lateinit var base: Recipe
        val k = kitchen {
            val paprika = ingredient("Paprika")
            val missing = (1..4).map { ingredient("Spice $it") }
            stock(paprika, 100.0)
            base = chicken()
            fun KitchenBuilder.RecipeBuilder.needs(vararg ingredients: Ingredient) = ingredients.forEach { line(it, 5.0, "g") }
            rub("Shopping rub") { needs(*missing.toTypedArray()) }
            rub("almost rub") { needs(missing[0]) }
            rub("Zesty rub") { needs(paprika) }
            rub("Ready rub") { needs(paprika) }
            val jarred = rub("Jarred rub") { needs(missing[0]) }
            prepared(jarred)
            rub("bold rub") { needs(paprika) }
        }
        val options = options(k, base)
        options.map { it.recipe.name } shouldBe
            listOf("Jarred rub", "bold rub", "Ready rub", "Zesty rub", "almost rub", "Shopping rub")
        options.map { it.match.bucket } shouldBe
            listOf(Bucket.READY, Bucket.READY, Bucket.READY, Bucket.READY, Bucket.ALMOST, Bucket.NEEDS_SHOPPING)
        options.first().match.madeAhead.shouldNotBeNull()
    }

    @Test
    fun `rated down sorts last even when it's the readiest`() {
        lateinit var base: Recipe
        val k = kitchen {
            val paprika = ingredient("Paprika")
            val cumin = ingredient("Cumin")
            stock(paprika, 100.0)
            base = chicken()
            val ready = rub("Ready rub") { line(paprika, 5.0, "g") }
            rub("Almost rub") { line(cumin, 5.0, "g") }
            cooked(base, on = today.minusDays(1), seasonings = listOf(ready), seasoningRating = Rating.DOWN)
        }
        names(k, base) shouldBe listOf("Almost rub", "Ready rub")
    }

    @Test
    fun `same names tie by id`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            rub("Rub")
            rub("rub")
        }
        options(k, base).map { it.recipe.id } shouldBe listOf(2L, 3L)
    }

    @Test
    fun `a planned meal's own reservations count as available`() {
        lateinit var base: Recipe
        var mealId = 0L
        val k = kitchen {
            val thighs = ingredient("Chicken thighs")
            stock(thighs, 400.0)
            base = recipe("Roast chicken", seasoning = Seasoning.RUBBED) { line(thighs, 800.0, "g") }
            rub("Cajun rub")
            mealId = planned(base, on = today, portions = 2).id
        }
        options(k, base, portions = 2).single().match.bucket shouldBe Bucket.ALMOST
        options(k, base, portions = 2, forMealId = mealId).single().match.bucket shouldBe Bucket.READY
    }

    // ---- Default pick ----

    @Test
    fun `the default is the first option`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            rub("Cajun rub")
            rub("Jerk rub")
        }
        defaultPick(k, base)?.recipe?.name shouldBe "Cajun rub"
    }

    @Test
    fun `the default skips the rub used the last time the base was cooked`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            val cajun = rub("Cajun rub")
            val jerk = rub("Jerk rub")
            cooked(base, on = today.minusDays(9), seasonings = listOf(jerk), seasoningRating = Rating.UP)
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun), seasoningRating = Rating.UP)
        }
        names(k, base) shouldBe listOf("Cajun rub", "Jerk rub")
        defaultPick(k, base)?.recipe?.name shouldBe "Jerk rub"
    }

    @Test
    fun `the default keeps the last rub when it's the only one`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            val cajun = rub("Cajun rub")
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun))
        }
        defaultPick(k, base)?.recipe?.name shouldBe "Cajun rub"
    }

    @Test
    fun `a last cook without a rub skips nothing`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            val cajun = rub("Cajun rub")
            rub("Jerk rub")
            cooked(base, on = today.minusDays(9), seasonings = listOf(cajun))
            cooked(base, on = today.minusDays(2))
        }
        defaultPick(k, base)?.recipe?.name shouldBe "Cajun rub"
    }

    @Test
    fun `no options means no default`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            rub("Steak rub", Protein.BEEF)
        }
        defaultPick(k, base).shouldBeNull()
    }
}

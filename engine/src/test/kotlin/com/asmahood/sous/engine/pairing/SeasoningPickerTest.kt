package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.LibraryStatus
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

/** [SeasoningPicker] (#14 AC2, AC4; #38 AC1; #387 AC5). */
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
        option.match.seasoning.portions shouldBe 2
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

    // ---- Default pick (#387 AC5: no rotation) ----

    private fun usedBefore(k: KitchenSnapshot, base: Recipe) =
        SeasoningPicker.usedBefore(k, PlanSimulator.simulate(k), base.id, 4)

    @Test
    fun `a base never used with a seasoning and coming with none has no default`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            rub("Cajun rub")
            rub("Jerk rub")
        }
        defaultPick(k, base).shouldBeNull()
    }

    @Test
    fun `the default is the rub used the last time, never a different one`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            val cajun = rub("Cajun rub")
            val jerk = rub("Jerk rub")
            cooked(base, on = today.minusDays(9), seasonings = listOf(jerk), seasoningRating = Rating.UP)
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun), seasoningRating = Rating.DOWN)
        }
        defaultPick(k, base)?.recipe?.name shouldBe "Cajun rub"
    }

    @Test
    fun `a planned meal counts as a use, by its day`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            val cajun = rub("Cajun rub")
            val jerk = rub("Jerk rub")
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun))
            planned(base, on = today.plusDays(3), seasonings = listOf(jerk))
        }
        defaultPick(k, base)?.recipe?.name shouldBe "Jerk rub"
    }

    @Test
    fun `the last use beats the one it comes with, which is the fallback`() {
        lateinit var base: Recipe
        lateinit var fresh: Recipe
        val k = kitchen {
            val own = rub("Cookbook rub")
            val cajun = rub("Cajun rub")
            base = recipe("Spice-rubbed chicken", protein = Protein.CHICKEN, seasoning = Seasoning.RUBBED, defaultSeasoning = own)
            fresh = recipe("Rubbed pork", protein = Protein.PORK, seasoning = Seasoning.RUBBED, defaultSeasoning = own)
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun))
        }
        defaultPick(k, base)?.recipe?.name shouldBe "Cajun rub"
        defaultPick(k, fresh)?.recipe?.name shouldBe "Cookbook rub"
    }

    @Test
    fun `the default doesn't need to suit the protein`() {
        lateinit var base: Recipe
        val k = kitchen {
            val beef = rub("Steak rub", Protein.BEEF)
            base = recipe("Roast chicken", protein = Protein.CHICKEN, seasoning = Seasoning.RUBBED, defaultSeasoning = beef)
        }
        defaultPick(k, base)?.recipe?.name shouldBe "Steak rub"
    }

    @Test
    fun `a seasoning of another kind than the base's now is never picked`() {
        lateinit var base: Recipe
        val k = kitchen {
            val cajun = rub("Cajun rub")
            val yogurt = marinade("Yogurt marinade")
            base = recipe("Roast chicken", protein = Protein.CHICKEN, seasoning = Seasoning.MARINATED, defaultSeasoning = cajun)
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun))
            cooked(base, on = today.minusDays(9), seasonings = listOf(yogurt))
        }
        defaultPick(k, base)?.recipe?.name shouldBe "Yogurt marinade"
        usedBefore(k, base).map { it.option.recipe.name } shouldBe listOf("Yogurt marinade")
    }

    @Test
    fun `a discarded trial is never picked, offered or used before`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            val cajun = rub("Cajun rub")
            val trial = recipe("AI rub", type = RecipeType.SPICE_RUB, libraryStatus = LibraryStatus.DISCARDED)
            cooked(base, on = today.minusDays(9), seasonings = listOf(cajun))
            cooked(base, on = today.minusDays(2), seasonings = listOf(trial))
        }
        defaultPick(k, base)?.recipe?.name shouldBe "Cajun rub"
        names(k, base) shouldBe listOf("Cajun rub")
        usedBefore(k, base).map { it.option.recipe.name } shouldBe listOf("Cajun rub")
    }

    @Test
    fun `a trial is used before with its dish but never offered from the library`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            rub("Cajun rub")
            val trial = recipe("AI rub", type = RecipeType.SPICE_RUB, libraryStatus = LibraryStatus.TRIAL)
            planned(base, on = today.plusDays(1), seasonings = listOf(trial))
        }
        names(k, base) shouldBe listOf("Cajun rub")
        usedBefore(k, base).map { it.option.recipe.name } shouldBe listOf("AI rub")
        defaultPick(k, base)?.recipe?.name shouldBe "AI rub"
    }

    @Test
    fun `used before lists what it comes with first, then the rest newest first, each once`() {
        lateinit var base: Recipe
        val k = kitchen {
            val own = rub("Cookbook rub")
            val cajun = rub("Cajun rub")
            val jerk = rub("Jerk rub")
            rub("Never used rub")
            base = recipe("Roast chicken", protein = Protein.CHICKEN, seasoning = Seasoning.RUBBED, defaultSeasoning = own)
            cooked(base, on = today.minusDays(20), seasonings = listOf(cajun))
            cooked(base, on = today.minusDays(9), seasonings = listOf(jerk), seasoningRating = Rating.UP)
            cooked(base, on = today.minusDays(5), seasonings = listOf(own))
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun))
        }
        usedBefore(k, base).map { Triple(it.option.recipe.name, it.lastUsed, it.comesWith) } shouldBe listOf(
            Triple("Cookbook rub", today.minusDays(5), true),
            Triple("Cajun rub", today.minusDays(2), false),
            Triple("Jerk rub", today.minusDays(9), false),
        )
        usedBefore(k, base)[2].option.pairingRating shouldBe Rating.UP
        defaultPick(k, base)?.recipe?.name shouldBe "Cajun rub"
    }

    @Test
    fun `what it comes with is listed though never used`() {
        lateinit var base: Recipe
        val k = kitchen {
            val own = rub("Cookbook rub")
            base = recipe("Roast chicken", protein = Protein.CHICKEN, seasoning = Seasoning.RUBBED, defaultSeasoning = own)
        }
        usedBefore(k, base).single().run {
            option.recipe.name shouldBe "Cookbook rub"
            lastUsed.shouldBeNull()
            comesWith shouldBe true
        }
    }

    @Test
    fun `a base that isn't seasoned has nothing used before and no default`() {
        lateinit var base: Recipe
        val k = kitchen {
            val cajun = rub("Cajun rub")
            base = chicken(seasoning = Seasoning.NONE)
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun))
        }
        usedBefore(k, base).shouldBeEmpty()
        defaultPick(k, base).shouldBeNull()
    }

    // ---- From your library (#389) ----

    private fun library(k: KitchenSnapshot, base: Recipe) =
        SeasoningPicker.library(k, PlanSimulator.simulate(k), base.id, 4).map { it.option.recipe.name to it.suits }

    @Test
    fun `the library lists those suiting the protein first, then the rest, hiding none`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            rub("Steak rub", Protein.BEEF)
            rub("Cajun rub", Protein.CHICKEN)
            rub("House rub")
        }
        library(k, base) shouldBe listOf("Cajun rub" to true, "House rub" to true, "Steak rub" to false)
    }

    @Test
    fun `the library leaves out what was used before and what it comes with`() {
        lateinit var base: Recipe
        val k = kitchen {
            val own = rub("Cookbook rub")
            val cajun = rub("Cajun rub")
            rub("Jerk rub")
            base = recipe("Roast chicken", protein = Protein.CHICKEN, seasoning = Seasoning.RUBBED, defaultSeasoning = own)
            cooked(base, on = today.minusDays(2), seasonings = listOf(cajun))
        }
        library(k, base) shouldBe listOf("Jerk rub" to true)
    }

    @Test
    fun `the library never offers a trial or a discarded one`() {
        lateinit var base: Recipe
        val k = kitchen {
            base = chicken()
            rub("Cajun rub")
            recipe("AI rub", type = RecipeType.SPICE_RUB, libraryStatus = LibraryStatus.TRIAL)
            recipe("Old AI rub", type = RecipeType.SPICE_RUB, libraryStatus = LibraryStatus.DISCARDED)
        }
        library(k, base) shouldBe listOf("Cajun rub" to true)
    }

    @Test
    fun `a side without a protein ranks by vegetables, a main without one counts every option as suiting`() {
        lateinit var side: Recipe
        lateinit var main: Recipe
        val k = kitchen {
            side = recipe("Roast carrots", type = RecipeType.SIDE, seasoning = Seasoning.SEASONED)
            main = chicken(protein = null)
            rub("Steak rub", Protein.BEEF)
            rub("Veg rub", Protein.VEGETABLES)
        }
        library(k, side) shouldBe listOf("Veg rub" to true, "Steak rub" to false)
        library(k, main) shouldBe listOf("Steak rub" to true, "Veg rub" to true)
    }

    @Test
    fun `an unseasoned or unknown base has no library`() {
        lateinit var plain: Recipe
        val k = kitchen {
            plain = chicken(seasoning = Seasoning.NONE)
            rub("Cajun rub")
        }
        library(k, plain).shouldBeEmpty()
        SeasoningPicker.library(k, PlanSimulator.simulate(k), baseId = 99, portions = 4).shouldBeEmpty()
    }

    // ---- Sauces (#387) ----

    @Test
    fun `a sauced main or side gets sauces`() {
        lateinit var wings: Recipe
        lateinit var greens: Recipe
        val k = kitchen {
            wings = recipe("Chicken wings", protein = Protein.CHICKEN, seasoning = Seasoning.SAUCED)
            greens = recipe("Greens", type = RecipeType.SIDE, seasoning = Seasoning.SAUCED)
            recipe("Honey garlic sauce", type = RecipeType.SAUCE)
            recipe("Tahini sauce", type = RecipeType.SAUCE, suits = setOf(Protein.VEGETABLES))
            rub("Cajun rub")
        }
        names(k, wings) shouldBe listOf("Honey garlic sauce")
        names(k, wings, suitsOnly = false) shouldBe listOf("Honey garlic sauce", "Tahini sauce")
        names(k, greens) shouldBe listOf("Honey garlic sauce", "Tahini sauce")
    }

    // ---- Sides (#364) ----

    private fun KitchenBuilder.glaze(name: String, vararg suits: Protein) =
        recipe(name, type = RecipeType.GLAZE, suits = suits.toSet())

    private fun KitchenBuilder.dressing(name: String, vararg suits: Protein) =
        recipe(name, type = RecipeType.DRESSING, suits = suits.toSet())

    private fun KitchenBuilder.side(name: String, seasoning: Seasoning, protein: Protein? = null) =
        recipe(name, type = RecipeType.SIDE, protein = protein, seasoning = seasoning)

    @Test
    fun `a seasoned side gets rubs, a glazed side glazes and a dressed side dressings`() {
        lateinit var seasoned: Recipe
        lateinit var glazed: Recipe
        lateinit var dressed: Recipe
        val k = kitchen {
            seasoned = side("Roast potatoes", Seasoning.SEASONED)
            glazed = side("Roast carrots", Seasoning.GLAZED)
            dressed = side("Green salad", Seasoning.DRESSED)
            rub("Herb rub")
            marinade("Lemon marinade")
            glaze("Honey butter glaze")
            dressing("Lemon vinaigrette")
        }
        names(k, seasoned) shouldBe listOf("Herb rub")
        names(k, glazed) shouldBe listOf("Honey butter glaze")
        names(k, dressed) shouldBe listOf("Lemon vinaigrette")
    }

    @Test
    fun `a side without a main protein is offered what suits vegetables, and what sets no suits`() {
        lateinit var unset: Recipe
        lateinit var none: Recipe
        val k = kitchen {
            unset = side("Roast carrots", Seasoning.GLAZED)
            none = side("Mash", Seasoning.GLAZED, protein = Protein.NONE)
            glaze("Honey butter glaze", Protein.VEGETABLES)
            glaze("Maple glaze")
            glaze("Teriyaki glaze", Protein.CHICKEN)
        }
        names(k, unset) shouldBe listOf("Honey butter glaze", "Maple glaze")
        names(k, none) shouldBe listOf("Honey butter glaze", "Maple glaze")
        names(k, unset, suitsOnly = false) shouldBe listOf("Honey butter glaze", "Maple glaze", "Teriyaki glaze")
    }

    @Test
    fun `a side with a main protein is filtered by it, like a main`() {
        lateinit var beans: Recipe
        val k = kitchen {
            beans = side("Bean salad", Seasoning.DRESSED, protein = Protein.LEGUMES)
            dressing("Cumin dressing", Protein.LEGUMES)
            dressing("Green dressing", Protein.VEGETABLES)
        }
        names(k, beans) shouldBe listOf("Cumin dressing")
    }

    @Test
    fun `one rub serves a rubbed main and a seasoned side`() {
        lateinit var chicken: Recipe
        lateinit var potatoes: Recipe
        val k = kitchen {
            chicken = chicken()
            potatoes = side("Roast potatoes", Seasoning.SEASONED)
            rub("Herb rub", Protein.CHICKEN, Protein.VEGETABLES)
        }
        names(k, chicken) shouldBe listOf("Herb rub")
        names(k, potatoes) shouldBe listOf("Herb rub")
    }

    @Test
    fun `a side's options rank by how they went with that side, and the default is its last one`() {
        lateinit var carrots: Recipe
        val k = kitchen {
            carrots = side("Roast carrots", Seasoning.GLAZED)
            val steak = recipe("Steak")
            val honey = glaze("Honey glaze")
            val maple = glaze("Maple glaze")
            val orange = glaze("Orange glaze")
            cooked(steak, on = today.minusDays(9), sides = listOf(carrots), sideSeasonings = mapOf(carrots to maple), seasoningRating = Rating.UP)
            cooked(steak, on = today.minusDays(2), sides = listOf(carrots), sideSeasonings = mapOf(carrots to orange), seasoningRating = Rating.DOWN)
            cooked(carrots, on = today.minusDays(1), seasonings = listOf(honey))
        }
        options(k, carrots).map { it.recipe.name to it.pairingRating } shouldBe listOf(
            "Maple glaze" to Rating.UP,
            "Honey glaze" to null,
            "Orange glaze" to Rating.DOWN,
        )
        // Honey glaze went with the carrots last.
        defaultPick(k, carrots)!!.recipe.name shouldBe "Honey glaze"
    }
}

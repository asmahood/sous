package com.asmahood.sous.engine.importer

import com.asmahood.sous.engine.model.RecipeType
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class PastedRecipeTextTest {

    private val full = """
        Weeknight dal
        Serves 4
        Prep time: 10 mins
        Cook time: 35 mins

        Ingredients:
        • 200g red lentils
        • 1 onion, chopped
        For the tarka:
        - 2 tbsp ghee
        - 1 tsp cumin seeds

        Method
        1. Rinse the lentils.
        2) Simmer with the onion for 25 minutes.
        Step 3: Fry the cumin in the ghee and pour over.
    """.trimIndent()

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "• 2 eggs|2 eggs",
            "•2 eggs|2 eggs",
            "- 2 eggs|2 eggs",
            "* 2 eggs|2 eggs",
            "– 2 eggs|2 eggs",
            "· salt|salt",
            "▪ salt|salt",
            "1. 2 eggs|2 eggs",
            "12) 2 eggs|2 eggs",
            "Step 1: 2 eggs|2 eggs",
            "1.5 cups flour|1.5 cups flour",
            "1 egg|1 egg",
            "1/2 tsp salt|1/2 tsp salt",
            "-1 tsp salt|-1 tsp salt",
            "'   2  cloves   garlic  '|2 cloves garlic",
            "salt &amp; pepper|salt & pepper",
        ],
    )
    fun `an ingredient line loses its list marker`(line: String, expected: String) {
        PastedRecipeText.ingredientLines(line) shouldBe listOf(expected)
    }

    @Test
    fun `blank lines, headings and sub-headings are dropped`() {
        PastedRecipeText.ingredientLines("Ingredients\n\n  \nFor the sauce:\n1 can tomatoes\n-\n\n2 tbsp oil") shouldBe
            listOf("1 can tomatoes", "2 tbsp oil")
    }

    @Test
    fun `a long line ending in a colon is kept`() {
        val line = "Whisk everything together until it looks like this:"
        PastedRecipeText.steps(line) shouldBe listOf(line)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "1. Rinse the lentils.|Rinse the lentils.",
            "1) Rinse the lentils.|Rinse the lentils.",
            "Step 1: Rinse the lentils.|Rinse the lentils.",
            "STEP 2. Rinse the lentils.|Rinse the lentils.",
            "step3 - Rinse the lentils.|Rinse the lentils.",
            "Rinse the lentils.|Rinse the lentils.",
        ],
    )
    fun `a step loses its numbering`(line: String, expected: String) {
        PastedRecipeText.steps(line) shouldBe listOf(expected)
    }

    @Test
    fun `a step heading alone is dropped`() {
        PastedRecipeText.steps("Step 1\nRinse.\nStep 2:\nSimmer.") shouldBe listOf("Rinse.", "Simmer.")
    }

    @Test
    fun `a paste splits at its headings`() {
        PastedRecipeText.split(full) shouldBe PastedSections(
            ingredientLines = listOf("200g red lentils", "1 onion, chopped", "2 tbsp ghee", "1 tsp cumin seeds"),
            steps = listOf(
                "Rinse the lentils.",
                "Simmer with the onion for 25 minutes.",
                "Fry the cumin in the ghee and pour over.",
            ),
        )
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "INGREDIENTS|Directions",
            "## Ingredients|### Instructions:",
            "ingredients :|Steps",
            "Ingredients|Preparation",
            "Ingredients|METHOD:",
        ],
    )
    fun `headings are read in any form`(ingredients: String, steps: String) {
        PastedRecipeText.split("$ingredients\n2 eggs\n$steps\nWhisk.") shouldBe
            PastedSections(listOf("2 eggs"), listOf("Whisk."))
    }

    @Test
    fun `a heading word inside a line isn't a heading`() {
        PastedRecipeText.split("Ingredients\nMethod of choice: any oil\nSteps\nFollow the steps below.") shouldBe
            PastedSections(listOf("Method of choice: any oil"), listOf("Follow the steps below."))
    }

    @Test
    fun `Windows and old Mac newlines split lines`() {
        PastedRecipeText.split(full.replace("\n", "\r\n")) shouldBe PastedRecipeText.split(full)
        PastedRecipeText.split(full.replace("\n", "\r")) shouldBe PastedRecipeText.split(full)
    }

    @Test
    fun `a paste without headings splits at its first numbered line`() {
        PastedRecipeText.split("2 eggs\n100g flour\n1. Whisk the eggs\n2. Fold in the flour") shouldBe PastedSections(
            ingredientLines = listOf("2 eggs", "100g flour"),
            steps = listOf("Whisk the eggs", "Fold in the flour"),
        )
    }

    @Test
    fun `a paste without headings or numbers splits at its first sentence`() {
        val long = "Pour the batter into a hot pan and cook it until the edges look set and golden brown"
        PastedRecipeText.split("2 eggs\n100g flour\n\nWhisk the eggs.\nFold in the flour\n$long") shouldBe PastedSections(
            ingredientLines = listOf("2 eggs", "100g flour"),
            steps = listOf("Whisk the eggs.", "Fold in the flour", long),
        )
        PastedRecipeText.split("2 eggs\n$long").steps shouldBe listOf(long)
    }

    @Test
    fun `a paste of only ingredient lines has no steps`() {
        PastedRecipeText.split("2 eggs\n100g flour\nsalt") shouldBe
            PastedSections(listOf("2 eggs", "100g flour", "salt"), emptyList())
    }

    @Test
    fun `with only a steps heading the lines above are ingredients`() {
        PastedRecipeText.split("2 eggs\n100g flour\nDirections:\nWhisk\nFry") shouldBe
            PastedSections(listOf("2 eggs", "100g flour"), listOf("Whisk", "Fry"))
    }

    @Test
    fun `with only an ingredients heading the lines below split by shape`() {
        PastedRecipeText.split("Pancakes\nIngredients\n2 eggs\n100g flour\n1. Whisk\n2. Fry") shouldBe
            PastedSections(listOf("2 eggs", "100g flour"), listOf("Whisk", "Fry"))
    }

    @Test
    fun `details are never ingredients`() {
        PastedRecipeText.split("Serves 4\nPrep: 5 mins\n2 eggs\n1. Whisk").ingredientLines shouldBe listOf("2 eggs")
        PastedRecipeText.split("Ingredients\nMakes 12\n2 eggs").ingredientLines shouldBe listOf("2 eggs")
    }

    @Test
    fun `an empty paste has nothing`() {
        PastedRecipeText.split("") shouldBe PastedSections(emptyList(), emptyList())
        PastedRecipeText.split(" \r\n\t\n").ingredientLines.shouldBeEmpty()
        PastedRecipeText.ingredientLines("").shouldBeEmpty()
        PastedRecipeText.steps("\n\n").shouldBeEmpty()
    }

    @Test
    fun `a paste becomes a recipe`() {
        PastedRecipeText.toRecipe(full, "https://example.com/dal") shouldBe ImportedRecipe(
            name = "Weeknight dal",
            servings = 4,
            prepMinutes = 10,
            cookMinutes = 35,
            totalMinutes = 45,
            ingredientLines = listOf("200g red lentils", "1 onion, chopped", "2 tbsp ghee", "1 tsp cumin seeds"),
            steps = listOf(
                "Rinse the lentils.",
                "Simmer with the onion for 25 minutes.",
                "Fry the cumin in the ghee and pour over.",
            ),
            imageUrl = null,
            sourceUrl = "https://example.com/dal",
        )
    }

    @Test
    fun `details are read in their other forms`() {
        val recipe = PastedRecipeText.toRecipe(
            "Flatbreads\nServings: 6 people\nPreparation time: 1 hr 15 mins\nCooking: 20 minutes\n" +
                "Total time: PT2H\nIngredients\n- 500g flour\nMethod\n- Knead.",
        )
        recipe.name shouldBe "Flatbreads"
        recipe.servings shouldBe 6
        recipe.prepMinutes shouldBe 75
        recipe.cookMinutes shouldBe 20
        recipe.totalMinutes shouldBe 120
        recipe.sourceUrl shouldBe ""
    }

    @Test
    fun `details in a paste without headings are read too`() {
        val recipe = PastedRecipeText.toRecipe("Makes: 12\nCook time: 10 mins\n2 eggs\n1. Whisk")
        recipe.name shouldBe ""
        recipe.servings shouldBe 12
        recipe.cookMinutes shouldBe 10
        recipe.prepMinutes.shouldBeNull()
        recipe.totalMinutes.shouldBeNull()
        recipe.ingredientLines shouldBe listOf("2 eggs")
    }

    @Test
    fun `the name skips details and sub-headings`() {
        PastedRecipeText.toRecipe("Serves 2\nFrom my notebook:\n• Lemon tart\nIngredients\n1 lemon").name shouldBe
            "Lemon tart"
    }

    @Test
    fun `the name loses a trailing recipe and the page's site name`() {
        PastedRecipeText.toRecipe("Flatbreads recipe\nIngredients\n500g flour").name shouldBe "Flatbreads"
        PastedRecipeText.toRecipe(
            "Flatbreads Recipe - Example Kitchen\nIngredients\n500g flour",
            sourceUrl = "https://examplekitchen.com/flatbreads",
        ).name shouldBe "Flatbreads"
    }

    @Test
    fun `an unreadable time isn't a detail`() {
        val recipe = PastedRecipeText.toRecipe("Prep: a while\nIngredients\n2 eggs")
        recipe.prepMinutes.shouldBeNull()
        recipe.name shouldBe "Prep: a while"
    }

    @Test
    fun `a paste with no title or details has none`() {
        val recipe = PastedRecipeText.toRecipe("Ingredients\n2 eggs\nSteps\nWhisk.")
        recipe.name shouldBe ""
        recipe.servings.shouldBeNull()
        recipe.prepMinutes.shouldBeNull()
        recipe.cookMinutes.shouldBeNull()
        recipe.totalMinutes.shouldBeNull()
        recipe.imageUrl.shouldBeNull()
    }

    @Test
    fun `nothing throws`() = runTest {
        checkAll(500, Arb.string(0..300)) { s ->
            PastedRecipeText.split(s)
            PastedRecipeText.toRecipe(s)
            PastedRecipeText.toRecipe("Ingredients\n$s\nMethod\n$s")
        }
    }

    @Test
    fun `a sub-heading naming a kind makes the recipe's own seasoning`() {
        val r = PastedRecipeText.toRecipe(
            """
            Sticky wings
            Ingredients
            1 kg chicken wings
            2 tbsp flour
            For the sauce:
            3 tbsp honey
            2 cloves garlic
            Method
            1. Bake the wings.
            """.trimIndent(),
        )
        r.ingredientLines shouldBe listOf("1 kg chicken wings", "2 tbsp flour")
        r.component shouldBe ImportedComponent(RecipeType.SAUCE, "Sticky wings sauce", listOf("3 tbsp honey", "2 cloves garlic"))
        PastedRecipeText.toRecipe(full).component.shouldBeNull()
    }
}

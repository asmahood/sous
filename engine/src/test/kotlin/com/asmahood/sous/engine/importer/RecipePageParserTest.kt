package com.asmahood.sous.engine.importer

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class RecipePageParserTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/import/$name")) { "missing fixture $name" }.readText()

    private fun found(html: String, url: String = PAGE): ImportedRecipe {
        val page = RecipePageParser.parse(html, url)
        return page.shouldBeInstanceOf<ParsedPage.Found>().recipe
    }

    /** A page with one JSON-LD block holding [json]. */
    private fun page(json: String, title: String = "Page title") =
        """<html><head><title>$title</title><script type="application/ld+json">$json</script></head></html>"""

    private fun recipe(fields: String) = page("""{"@type": "Recipe", $fields}""")

    // --- Fixture pages ---

    @Test
    fun `a Yoast graph with HowToSections reads every field`() {
        val r = found(fixture("yoast-graph.html"), "https://kitchen.example.com/lemon-chicken-orzo/")

        r shouldBe ImportedRecipe(
            name = "Weeknight Lemon Chicken Orzo",
            servings = 4,
            prepMinutes = 10,
            cookMinutes = 25,
            totalMinutes = 35,
            ingredientLines = listOf(
                "1 lb boneless chicken thighs, cut into bite-size pieces",
                "1 cup orzo",
                "2 cups chicken stock",
                "1 lemon, zested & juiced",
                "2 cups baby spinach",
            ),
            steps = listOf(
                "Season the chicken with salt and pepper.",
                "Brown the chicken in a large skillet over medium-high heat, about 6 minutes.",
                "Stir in the orzo and stock, cover and simmer for 12 minutes.",
                "Stir in the lemon zest, juice and spinach until wilted.",
            ),
            imageUrl = "https://kitchen.example.com/wp-content/uploads/orzo-1x1.jpg",
            sourceUrl = "https://kitchen.example.com/lemon-chicken-orzo/",
        )
    }

    @Test
    fun `an array type with HowToSteps strips tags and entities and resolves a relative image`() {
        val r = found(fixture("array-type.html"), "https://food.example.com/recipes/black-bean-soup")

        r.name shouldBe "Smoky Black Bean Soup"
        r.servings shouldBe 6
        r.prepMinutes shouldBe 15
        r.cookMinutes shouldBe 45
        r.totalMinutes shouldBe 60 // prep + cook, as totalTime is missing
        r.ingredientLines shouldBe listOf(
            "2 tbsp olive oil",
            "1 onion, finely chopped",
            "2 (15‑oz) cans black beans, drained & rinsed",
            "1 tsp smoked paprika",
            "4 cups vegetable broth",
        )
        r.steps shouldBe listOf(
            "Heat the oil in a large pot and cook the onion until soft, about 8 minutes.",
            "Add the beans, paprika and broth; bring to a boil.",
            "Simmer for 30 minutes, then blend half the soup & stir it back in.",
        )
        r.imageUrl shouldBe "https://food.example.com/images/black-bean-soup.jpg"
    }

    @Test
    fun `a top-level array with string instructions and lenient durations`() {
        val r = found(fixture("string-instructions.html"))

        r.name shouldBe "Overnight Oats"
        r.servings shouldBe 2
        r.prepMinutes shouldBe 5
        r.cookMinutes.shouldBeNull()
        r.totalMinutes shouldBe 485
        r.steps shouldBe listOf(
            "Stir everything together in a jar.",
            "Cover and refrigerate overnight.",
            "Top with fruit in the morning.",
        )
        r.imageUrl shouldBe "https://cdn.example.org/oats.jpg"
    }

    @Test
    fun `a malformed block is skipped and the next one is read`() {
        val r = found(fixture("broken-then-valid.html"))

        r.name shouldBe "Garlic Butter Green Beans"
        r.servings shouldBe 4
        r.totalMinutes shouldBe 15
        r.ingredientLines shouldBe listOf("1 lb green beans, trimmed", "2 tbsp butter", "2 cloves garlic, minced")
        r.steps shouldBe listOf(
            "Boil the beans for 4 minutes; drain.",
            "Melt the butter, add the garlic and toss with the beans.",
        )
    }

    @Test
    fun `a page without a Recipe in its JSON-LD has no recipe`() {
        RecipePageParser.parse(fixture("no-recipe.html"), PAGE) shouldBe ParsedPage.NoRecipe
    }

    @Test
    fun `a page with no scripts, or empty input, has no recipe`() {
        RecipePageParser.parse("<html><body><h1>Hi</h1></body></html>", PAGE) shouldBe ParsedPage.NoRecipe
        RecipePageParser.parse("", PAGE) shouldBe ParsedPage.NoRecipe
        RecipePageParser.parse(page("   "), PAGE) shouldBe ParsedPage.NoRecipe
    }

    @Test
    fun `random input never throws`() = runTest {
        checkAll(200, Arb.string(0..200)) { s ->
            RecipePageParser.parse(s, PAGE)
            RecipePageParser.parse(page(s), PAGE)
        }
    }

    // --- Finding the Recipe ---

    @Test
    fun `a Recipe nested under mainEntity is found`() {
        val html = page("""{"@type": "WebPage", "mainEntity": {"@type": "Recipe", "name": "Nested"}}""")
        found(html).name shouldBe "Nested"
    }

    @Test
    fun `a full schema URL type counts as Recipe`() {
        found(page("""{"@type": "https://schema.org/Recipe", "name": "Full"}""")).name shouldBe "Full"
        found(page("""{"@type": "schema:Recipe", "name": "Prefixed"}""")).name shouldBe "Prefixed"
    }

    @Test
    fun `a Recipe with ingredients wins over an empty one before it`() {
        val html = page("""[{"@type": "Recipe", "name": "Teaser"}, {"@type": "Recipe", "name": "Real", "recipeIngredient": ["1 egg"]}]""")
        found(html).name shouldBe "Real"
    }

    @Test
    fun `an empty Recipe is still found`() {
        val r = found(page("""{"@type": "Recipe"}""", title = "Tom &amp; Jerry's Pie"))
        r.name shouldBe "Tom & Jerry's Pie"
        r.ingredientLines shouldBe emptyList()
        r.steps shouldBe emptyList()
        r.servings.shouldBeNull()
        r.imageUrl.shouldBeNull()
    }

    @Test
    fun `a JSON-LD block over the size cap is skipped`() {
        val padding = " ".repeat(RecipePageParser.MAX_BLOCK_CHARS)
        RecipePageParser.parse(page("""{"@type": "Recipe", "name": "Big"}$padding"""), PAGE) shouldBe ParsedPage.NoRecipe
    }

    @Test
    fun `deeply nested JSON doesn't overflow`() {
        val deep = "[".repeat(5_000) + """{"@type": "Recipe", "name": "Deep"}""" + "]".repeat(5_000)
        RecipePageParser.parse(page(deep), PAGE) shouldBe ParsedPage.NoRecipe
    }

    @Test
    fun `a CDATA-wrapped block is read`() {
        val html = page("""//<![CDATA[
            {"@type": "Recipe", "name": "Wrapped"}
            //]]>""")
        found(html).name shouldBe "Wrapped"
    }

    // --- Fields ---

    @Test
    fun `legacy ingredients and a single-string ingredient are read`() {
        found(recipe(""""ingredients": ["1 egg", "<b>2</b> cups flour"]""")).ingredientLines shouldBe
            listOf("1 egg", "2 cups flour")
        found(recipe(""""recipeIngredient": "1 cup rice"""")).ingredientLines shouldBe listOf("1 cup rice")
    }

    @Test
    fun `name falls back to the page title when blank`() {
        found(page("""{"@type": "Recipe", "name": " "}""", title = "From Title")).name shouldBe "From Title"
        found(page("""{"@type": "Recipe", "name": ["", "From Array"]}""")).name shouldBe "From Array"
    }

    @Test
    fun `double-encoded entities are decoded`() {
        found(recipe(""""name": "Mac &amp;amp; Cheese"""")).name shouldBe "Mac & Cheese"
    }

    @Test
    fun `instructions as strings, ItemList, names and HTML paragraphs`() {
        found(recipe(""""recipeInstructions": ["Mix.", "  ", "Bake."]""")).steps shouldBe listOf("Mix.", "Bake.")
        found(
            recipe(
                """"recipeInstructions": {"@type": "ItemList", "itemListElement": [
                    {"@type": "HowToStep", "name": "Only a name"},
                    {"@type": "HowToDirection", "description": "Only a description"},
                    {"@type": "HowToStep"},
                    [{"@type": "HowToStep", "text": "In a nested array"}]
                ]}""",
            ),
        ).steps shouldBe listOf("Only a name", "Only a description", "In a nested array")
        found(recipe(""""recipeInstructions": "<p>Mix.</p><p>Bake &amp; cool.</p>"""")).steps shouldBe
            listOf("Mix.", "Bake & cool.")
        found(recipe(""""recipeInstructions": "Mix.<br>Bake.<br/>Cool."""")).steps shouldBe
            listOf("Mix.", "Bake.", "Cool.")
        found(recipe(""""recipeInstructions": "Mix it all, then bake."""")).steps shouldBe
            listOf("Mix it all, then bake.")
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "'\"https://img.example.com/a.jpg\"'                         | https://img.example.com/a.jpg",
            "'[\"\", \"data:image/png;base64,AAAA\", \"/b.jpg\"]'        | https://site.example.com/b.jpg",
            "'\"//cdn.example.com/c.jpg\"'                                | https://cdn.example.com/c.jpg",
            "'{\"@type\": \"ImageObject\", \"contentUrl\": \"d.jpg\"}'    | https://site.example.com/recipes/d.jpg",
            "'[{\"@type\": \"ImageObject\", \"url\": [\"e.jpg\"]}]'       | https://site.example.com/recipes/e.jpg",
            "'\"/with space.jpg\"'                                        | https://site.example.com/with%20space.jpg",
            "'\"data:image/png;base64,AAAA\"'                             | ",
            "'\"ftp://x.example.com/f.jpg\"'                              | ",
            "'\"bad|uri\"'                                                | ",
            "'{\"@id\": \"#missing\"}'                                    | ",
            "'null'                                                       | ",
        ],
    )
    fun `image forms`(image: String, expected: String?) {
        found(recipe(""""image": $image"""), "https://site.example.com/recipes/pie").imageUrl shouldBe expected
    }

    @Test
    fun `an image referenced by id resolves to the ImageObject in the same block`() {
        val html = page(
            """{"@graph": [
                {"@type": "ImageObject", "@id": "#img", "url": "https://site.example.com/g.jpg"},
                {"@type": "Recipe", "name": "Ref", "image": {"@id": "#img"}}
            ]}""",
        )
        found(html).imageUrl shouldBe "https://site.example.com/g.jpg"
    }

    @Test
    fun `relative images on a path-less or unusable page URL`() {
        found(recipe(""""image": "h.jpg""""), "https://site.example.com").imageUrl shouldBe
            "https://site.example.com/h.jpg"
        found(recipe(""""image": "h.jpg""""), "not a url").imageUrl.shouldBeNull()
        found(recipe(""""image": "https://ok.example.com/h.jpg""""), "not a url").imageUrl shouldBe
            "https://ok.example.com/h.jpg"
    }

    // --- Yield ---

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "'\"4\"'                     | 4",
            "'\"4 servings\"'            | 4",
            "'\"Serves 4-6\"'            | 4",
            "'4'                         | 4",
            "'4.0'                       | 4",
            "'[\"4\", \"4 servings\"]'   | 4",
            "'[\"a dozen\", \"12\"]'     | 12",
            "'\"a dozen\"'               | ",
            "'\"0\"'                     | ",
            "'\"99999999999\"'           | ",
            "'null'                      | ",
        ],
    )
    fun `yield forms`(value: String, expected: Int?) {
        found(recipe(""""recipeYield": $value""")).servings shouldBe expected
    }

    @Test
    fun `no yield is null servings`() {
        RecipePageParser.servings(null).shouldBeNull()
        RecipePageParser.servings(buildJsonArray { add(JsonPrimitive("x")); add("6 portions") }) shouldBe 6
    }

    // --- Durations ---

    @ParameterizedTest(name = "[{index}] {0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "PT20M                 | 20",
            "PT1H30M               | 90",
            "PT90S                 | 2",
            "P1DT2H                | 1560",
            "P0Y0M0DT0H35M         | 35",
            "P0DT1H5M0.000S        | 65",
            "PT1H30                | 90",
            "PT20.5M               | 21",
            "'PT 20 M'             | 20",
            "P1W                   | 10080",
            "P1M                   | ",
            "P0Y0M0DT0H0M0.000S    | ",
            "PT0M                  | ",
            "-PT20M                | ",
            "P100D                 | ",
            "PT                    | ",
            "'1 hr 15 mins'        | 75",
            "'45 minutes'          | 45",
            "'2 hours'             | 120",
            "'1 day'               | 1440",
            "'30 seconds'          | 1",
            "'about an hour'       | ",
            "'   '                 | ",
        ],
    )
    fun `duration forms`(raw: String, expected: Int?) {
        RecipePageParser.minutes(raw) shouldBe expected
    }

    @Test
    fun `no time is null minutes`() {
        RecipePageParser.minutes(null).shouldBeNull()
        RecipePageParser.minutes("PT9223372036854775807H").shouldBeNull()
    }

    @Test
    fun `total stays null unless both prep and cook are known`() {
        found(recipe(""""prepTime": "PT10M"""")).totalMinutes.shouldBeNull()
        found(recipe(""""prepTime": "PT10M", "cookTime": "PT5M", "totalTime": "PT1H"""")).totalMinutes shouldBe 60
    }

    private companion object {
        const val PAGE = "https://site.example.com/recipes/pie"
    }
}

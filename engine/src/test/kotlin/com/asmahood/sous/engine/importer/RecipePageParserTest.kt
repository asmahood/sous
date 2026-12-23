package com.asmahood.sous.engine.importer

import com.asmahood.sous.engine.model.RecipeType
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

    // --- Microdata ---

    /** A page whose body holds [body] and no JSON-LD. */
    private fun microPage(body: String, title: String = "Page title") =
        "<html><head><title>$title</title></head><body>$body</body></html>"

    /** A page with one microdata Recipe item holding [props]. */
    private fun microRecipe(props: String) =
        microPage("""<div itemscope itemtype="https://schema.org/Recipe">$props</div>""")

    @Test
    fun `a microdata page reads every field`() {
        val r = found(fixture("microdata.html"), "https://kitchen.example.com/maple-carrots")

        r shouldBe ImportedRecipe(
            name = "Maple Roasted Carrots",
            servings = 4,
            prepMinutes = 10,
            cookMinutes = 25,
            totalMinutes = 35,
            ingredientLines = listOf(
                "1 lb carrots, peeled & halved",
                "2 tbsp maple syrup",
                "1 tbsp olive oil",
            ),
            steps = listOf(
                "Heat the oven to 425°F.",
                "Toss the carrots with the syrup and oil.",
                "Roast until tender and browned, about 25 minutes.",
            ),
            imageUrl = "https://kitchen.example.com/images/maple-carrots.jpg",
            sourceUrl = "https://kitchen.example.com/maple-carrots",
        )
    }

    @Test
    fun `JSON-LD wins over microdata when a page has both`() {
        val r = found(fixture("microdata-and-jsonld.html"))

        r.name shouldBe "Garlic Bread (JSON-LD)"
        r.servings shouldBe 6
        r.cookMinutes shouldBe 12
        r.ingredientLines shouldBe listOf("1 baguette", "4 tbsp butter", "3 cloves garlic")
        r.steps shouldBe listOf("Mix the butter and garlic.", "Spread on the bread and bake.")
    }

    @Test
    fun `a page with neither JSON-LD nor microdata Recipe is NoRecipe`() {
        RecipePageParser.parse(fixture("no-recipe.html"), PAGE) shouldBe ParsedPage.NoRecipe
        val article = microPage(
            """<article itemscope itemtype="https://schema.org/Article">
                 <h1 itemprop="name">Ten Kitchen Tools</h1>
                 <div itemscope itemtype="https://schema.org/Recipes"><span itemprop="name">Nope</span></div>
                 <div itemscope><span itemprop="name">No type</span></div>
               </article>""",
        )
        RecipePageParser.parse(article, PAGE) shouldBe ParsedPage.NoRecipe
    }

    @Test
    fun `a nested item's properties are not the recipe's`() {
        val r = found(
            microRecipe(
                """<div itemprop="author" itemscope itemtype="https://schema.org/Person">
                     <span itemprop="name">Sam</span>
                     <img itemprop="image" src="/sam.jpg">
                   </div>
                   <div itemscope itemtype="https://schema.org/NutritionInformation">
                     <span itemprop="recipeIngredient">not an ingredient</span>
                   </div>
                   <span itemprop="recipeIngredient">1 egg</span>""",
            ),
        )
        r.name shouldBe "Page title"
        r.imageUrl.shouldBeNull()
        r.ingredientLines shouldBe listOf("1 egg")
    }

    @Test
    fun `an empty microdata recipe is found with the page title as its name`() {
        found(microPage("""<div itemscope itemtype="https://schema.org/Recipe"></div>""", title = "Soup")) shouldBe
            ImportedRecipe(
                name = "Soup",
                servings = null,
                prepMinutes = null,
                cookMinutes = null,
                totalMinutes = null,
                ingredientLines = emptyList(),
                steps = emptyList(),
                imageUrl = null,
                sourceUrl = PAGE,
            )
    }

    @Test
    fun `the first microdata recipe with ingredients or steps is preferred`() {
        val html = microPage(
            """<div itemscope itemtype="https://schema.org/Recipe"><span itemprop="name">Teaser</span></div>
               <div itemscope itemtype="https://schema.org/Recipe">
                 <span itemprop="name">Full</span><span itemprop="ingredients">1 cup rice</span>
               </div>""",
        )
        val r = found(html)
        r.name shouldBe "Full"
        r.ingredientLines shouldBe listOf("1 cup rice") // legacy ingredients
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "https://schema.org/Recipe",
            "http://schema.org/Recipe",
            "https://schema.org/Recipe/",
            "//schema.org/recipe",
            "schema.org/Recipe",
            "https://schema.org/Thing https://schema.org/Recipe",
        ],
    )
    fun `microdata recipe types`(type: String) {
        val html = microPage("""<div itemscope itemtype="$type"><span itemprop="name">Typed</span></div>""")
        found(html).name shouldBe "Typed"
    }

    @Test
    fun `a content attribute wins over text and times fall back to text`() {
        val r = found(
            microRecipe(
                """<span itemprop="name" content="From content">From text</span>
                   <span itemprop="recipeYield" content="8">Serves a crowd</span>
                   <span itemprop="prepTime">15 mins</span>
                   <time itemprop="cookTime" datetime="  ">1 hr</time>""",
            ),
        )
        r.name shouldBe "From content"
        r.servings shouldBe 8
        r.prepMinutes shouldBe 15
        r.cookMinutes shouldBe 60
        r.totalMinutes shouldBe 75
    }

    @Test
    fun `plain instruction blocks split per item, paragraph or line break`() {
        found(
            microRecipe(
                """<ol itemprop="recipeInstructions">
                     <li itemprop="recipeInstructions">Chop the onion.</li>
                     <li>Fry it
                       until golden.</li>
                   </ol>""",
            ),
        ).steps shouldBe listOf("Chop the onion.", "Fry it until golden.")
        found(microRecipe("""<div itemprop="recipeInstructions"><p>Boil.</p><p></p><p>Drain.</p></div>"""))
            .steps shouldBe listOf("Boil.", "Drain.")
        found(microRecipe("""<div itemprop="recipeInstructions">Whisk the eggs<br>Cook <b>gently</b><br/></div>"""))
            .steps shouldBe listOf("Whisk the eggs", "Cook gently")
        found(microRecipe("""<meta itemprop="recipeInstructions" content="Stir.&#10;Serve.">"""))
            .steps shouldBe listOf("Stir.", "Serve.")
    }

    @Test
    fun `HowToSections give their steps but not their headings`() {
        val r = found(
            microRecipe(
                """<div itemprop="recipeInstructions" itemscope itemtype="https://schema.org/HowToSection">
                     <h3 itemprop="name">For the sauce</h3>
                     <div itemprop="itemListElement" itemscope itemtype="https://schema.org/HowToStep">
                       <span itemprop="text">Melt the butter.</span>
                     </div>
                     <div itemprop="itemListElement" itemscope itemtype="https://schema.org/HowToStep">
                       <span itemprop="name">Add the flour.</span>
                     </div>
                   </div>
                   <div itemprop="recipeInstructions" itemscope itemtype="https://schema.org/HowToSection">
                     <div itemprop="step" itemscope itemtype="https://schema.org/HowToStep">Serve warm.</div>
                     <div itemprop="step" itemscope itemtype="https://schema.org/HowToStep"> </div>
                   </div>""",
            ),
        )
        r.steps shouldBe listOf("Melt the butter.", "Add the flour.", "Serve warm.")
    }

    @Test
    fun `microdata image forms`() {
        fun image(props: String) = found(microRecipe(props), "https://site.example.com/recipes/pie").imageUrl

        image("""<meta itemprop="image" content="https://img.example.com/a.jpg">""") shouldBe
            "https://img.example.com/a.jpg"
        image("""<link itemprop="image" href="b.jpg">""") shouldBe "https://site.example.com/recipes/b.jpg"
        image("""<img itemprop="image" src="data:image/png;base64,AAAA"><img itemprop="image" src="/c.jpg">""") shouldBe
            "https://site.example.com/c.jpg"
        image(
            """<div itemprop="image" itemscope itemtype="https://schema.org/ImageObject">
                 <meta itemprop="url" content="//cdn.example.com/d.jpg">
               </div>""",
        ) shouldBe "https://cdn.example.com/d.jpg"
        image("""<div itemprop="image" itemscope itemtype="https://schema.org/ImageObject"></div>""").shouldBeNull()
        image("""<span itemprop="image">not a url</span>""").shouldBeNull()
    }

    @Test
    fun `a deeply nested microdata page reads without throwing`() {
        val depth = 10_000
        val html = microRecipe(
            "<div>".repeat(depth) + """<span itemprop="recipeIngredient">1 pinch salt</span>""" + "</div>".repeat(depth) +
                """<div itemprop="recipeInstructions">""" + "<span>".repeat(depth) + "Season." + "</span>".repeat(depth) +
                "</div>",
        )
        RecipePageParser.parse(html, PAGE).shouldBeInstanceOf<ParsedPage.Found>()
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

    // --- Name ---

    @ParameterizedTest(name = "{0} on {1}")
    @CsvSource(
        delimiterString = " => ",
        value = [
            "Chilli con carne recipe => https://www.bbcgoodfood.com/recipes/chilli => Chilli con carne",
            "Chilli con carne Recipe => https://a.example/x => Chilli con carne",
            "Chilli con carne RECIPE => https://a.example/x => Chilli con carne",
            "Chilli con carne recipe | BBC Good Food => https://www.bbcgoodfood.com/recipes/chilli => Chilli con carne",
            "Pad thai - Serious Eats => https://seriouseats.com/pad-thai => Pad thai",
            "Pad thai – Serious Eats => https://seriouseats.com/pad-thai => Pad thai",
            "Pad thai — Serious Eats => https://seriouseats.com/pad-thai => Pad thai",
            "Pad thai Recipe | example.com => https://example.com/pad-thai => Pad thai",
            "Pad thai | The Kitchen => https://cooking.thekitchen.co.uk/p => Pad thai",
            "Pasta - Quick and Easy => https://example.com/pasta => Pasta - Quick and Easy",
            "Pasta | BBC Good Food => https://example.com/pasta => Pasta | BBC Good Food",
            "Pasta | BBC Good Food => not a url => Pasta | BBC Good Food",
            "Pasta | BBC Good Food => '' => Pasta | BBC Good Food",
            "Pasta | !!! => https://example.com/pasta => Pasta | !!!",
            "Recipe for disaster pie => https://a.example/x => Recipe for disaster pie",
            "Family recipe book => https://a.example/x => Family recipe book",
            "Weeknight recipes => https://a.example/x => Weeknight recipes",
            "Recipe => https://a.example/x => Recipe",
            "Recipe | BBC Good Food => https://www.bbcgoodfood.com/r => Recipe",
            "Lasagnarecipe => https://a.example/x => Lasagnarecipe",
        ],
    )
    fun `a trailing site name and recipe are trimmed from the name`(name: String, url: String, expected: String) {
        RecipePageParser.recipeName(name, url) shouldBe expected
    }

    @Test
    fun `JSON-LD, microdata and page-title names are trimmed`() {
        val url = "https://www.bbcgoodfood.com/recipes/chilli"
        found(recipe(""""name": "Chilli con carne recipe""""), url).name shouldBe "Chilli con carne"
        found(page("""{"@type": "Recipe"}""", title = "Chilli con carne recipe | BBC Good Food"), url).name shouldBe
            "Chilli con carne"
        found(
            microPage("""<div itemscope itemtype="https://schema.org/Recipe"><span itemprop="name">Chilli Recipe</span></div>"""),
            url,
        ).name shouldBe "Chilli"
    }

    // --- The recipe's own seasoning (#391) ---

    @Test
    fun `a WP Recipe Maker marinade group becomes the component`() {
        val html = """<html><head><title>T</title><script type="application/ld+json">
            {"@type": "Recipe", "name": "Tandoori chicken",
             "recipeIngredient": ["1 kg chicken thighs", "1 onion", "200 g yoghurt", "2 tbsp garam masala", "1 lemon, juiced"],
             "recipeInstructions": [
               {"@type": "HowToSection", "name": "Marinade", "itemListElement": [{"@type": "HowToStep", "text": "Mix the marinade."}]},
               {"@type": "HowToSection", "name": "Chicken", "itemListElement": [{"@type": "HowToStep", "text": "Roast the chicken."}]}
             ]}
            </script></head><body>
            <div class="wprm-recipe-ingredient-group"><h4 class="wprm-recipe-group-name">Chicken</h4>
              <ul class="wprm-recipe-ingredients"><li>▢ 1 kg chicken thighs</li><li>▢ 1 onion</li></ul></div>
            <div class="wprm-recipe-ingredient-group"><h4 class="wprm-recipe-group-name">Marinade</h4>
              <ul class="wprm-recipe-ingredients"><li>▢ 200 g yoghurt</li><li>▢ 2 tbsp garam masala</li><li>▢ 1 lemon , juiced</li></ul></div>
            </body></html>"""
        val r = found(html)
        r.ingredientLines shouldBe listOf("1 kg chicken thighs", "1 onion")
        r.steps shouldBe listOf("Roast the chicken.")
        r.component shouldBe ImportedComponent(
            RecipeType.MARINADE,
            "Tandoori chicken marinade",
            listOf("200 g yoghurt", "2 tbsp garam masala", "1 lemon, juiced"),
            listOf("Mix the marinade."),
        )
    }

    @Test
    fun `a Tasty Recipes heading and list, amounts written differently, becomes the component`() {
        val html = """<html><head><script type="application/ld+json">
            {"@type": "Recipe", "name": "Wings", "recipeIngredient": ["1 kg wings", "1/2 cup flour", "1/4 cup honey", "3 cloves garlic"],
             "recipeInstructions": ["Dust the wings.", "Bake.", "Toss in the sauce."]}
            </script></head><body><div class="tasty-recipes-ingredients-body">
            <h4>For the wings</h4><ul><li>1 kg wings</li><li>½ cup flour</li></ul>
            <p><strong>For the honey garlic sauce</strong></p><ul><li>¼ cup honey</li><li>3 cloves garlic</li></ul>
            </div></body></html>"""
        val r = found(html)
        r.ingredientLines shouldBe listOf("1 kg wings", "1/2 cup flour")
        r.steps shouldBe listOf("Dust the wings.", "Bake.", "Toss in the sauce.")
        r.component shouldBe ImportedComponent(RecipeType.SAUCE, "Honey garlic sauce", listOf("1/4 cup honey", "3 cloves garlic"))
    }

    @Test
    fun `a heading line in recipeIngredient starts the component`() {
        val r = found(recipe(""""name": "Steak", "recipeIngredient": ["2 steaks", "For the rub:", "1 tsp salt", "1 tsp paprika"]"""))
        r.ingredientLines shouldBe listOf("2 steaks")
        r.component shouldBe ImportedComponent(RecipeType.SPICE_RUB, "Steak rub", listOf("1 tsp salt", "1 tsp paprika"))
    }

    @Test
    fun `a page without a seasoning group has no component`() {
        val html = """<html><head><script type="application/ld+json">
            {"@type": "Recipe", "name": "Dal", "recipeIngredient": ["200 g lentils", "1 onion", "1 tsp cumin"]}
            </script></head><body><h3>Ingredients</h3><ul><li>200 g lentils</li><li>1 onion</li></ul>
            <h4>Tarka</h4><ul><li>1 tsp cumin</li></ul></body></html>"""
        val r = found(html)
        r.ingredientLines shouldBe listOf("200 g lentils", "1 onion", "1 tsp cumin")
        r.component.shouldBeNull()
    }

    @Test
    fun `a whole page that is the sauce keeps its lines`() {
        val html = """<html><head><script type="application/ld+json">
            {"@type": "Recipe", "name": "Sauce", "recipeIngredient": ["1 can tomatoes", "1 tbsp oil"]}
            </script></head><body><h4>Sauce</h4><ul><li>1 can tomatoes</li><li>1 tbsp oil</li></ul></body></html>"""
        found(html).component.shouldBeNull()
    }

    private companion object {
        const val PAGE = "https://site.example.com/recipes/pie"
    }
}

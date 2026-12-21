package com.asmahood.sous.engine.backup

import com.asmahood.sous.engine.model.CookNote
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeStep
import com.asmahood.sous.engine.model.RecipeType
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class RecipeMarkdownTest {

    private val zone = ZoneId.of("America/Toronto")
    private val at = Instant.parse("2026-11-30T12:00:00Z")

    private fun recipe(
        name: String = "Chicken curry",
        type: RecipeType = RecipeType.MAIN,
        prep: Int? = 15,
        cook: Int? = 70,
        sourceUrl: String? = "https://example.com/curry",
    ) = Recipe(
        id = 7,
        name = name,
        type = type,
        servings = 4,
        prepMinutes = prep,
        cookMinutes = cook,
        source = RecipeSource.URL,
        sourceUrl = sourceUrl,
        createdAt = at,
        updatedAt = at,
    )

    private fun line(position: Int, text: String, optional: Boolean = false) = RecipeIngredient(
        recipeId = 7,
        position = position,
        originalText = text,
        ingredientId = 1,
        optional = optional,
    )

    private fun step(position: Int, text: String) = RecipeStep(recipeId = 7, position = position, text = text)

    private fun note(id: Long, text: String, createdAt: Instant) =
        CookNote(id = id, recipeId = 7, text = text, createdAt = createdAt, updatedAt = createdAt)

    @Test
    fun `a full recipe has every section in order`() {
        val markdown = RecipeMarkdown.format(
            MarkdownRecipe(
                recipe = recipe(),
                ingredients = listOf(line(1, "1 tbsp chili flakes", optional = true), line(0, "2 cloves garlic, minced")),
                steps = listOf(step(1, "Add the garlic."), step(0, "Fry the onions.")),
                cuisines = listOf("Indian", "Thai"),
                tags = listOf("Weeknight", "Spicy"),
                notes = listOf(
                    note(2, "Less salt next time.", Instant.parse("2026-12-01T15:00:00Z")),
                    // 03:00 UTC is still Nov 30 in Toronto.
                    note(1, "Great with rice.", Instant.parse("2026-12-01T03:00:00Z")),
                ),
                photoEntry = "photos/3f2a.jpg",
            ),
            zone,
        )

        markdown shouldBe """
            |# Chicken curry
            |
            |![Chicken curry](../photos/3f2a.jpg)
            |
            |- **Type:** Main
            |- **Servings:** 4
            |- **Prep:** 15 min
            |- **Cook:** 1 h 10 min
            |- **Cuisines:** Indian, Thai
            |- **Tags:** Weeknight, Spicy
            |- **Source:** https://example.com/curry
            |
            |## Ingredients
            |
            |- 2 cloves garlic, minced
            |- 1 tbsp chili flakes (optional)
            |
            |## Steps
            |
            |1. Fry the onions.
            |2. Add the garlic.
            |
            |## Notes
            |
            |- **2026-11-30:** Great with rice.
            |- **2026-12-01:** Less salt next time.
            |
        """.trimMargin()
    }

    @Test
    fun `a bare recipe has only its title and details`() {
        val markdown = RecipeMarkdown.format(
            MarkdownRecipe(
                recipe = recipe(name = "Dry rub", type = RecipeType.SPICE_RUB, prep = null, cook = null, sourceUrl = null),
                ingredients = emptyList(),
                steps = emptyList(),
            ),
            zone,
        )

        markdown shouldBe """
            |# Dry rub
            |
            |- **Type:** Spice rub
            |- **Servings:** 4
            |
        """.trimMargin()
    }

    @Test
    fun `multi-line text stays inside its list item`() {
        val markdown = RecipeMarkdown.format(
            MarkdownRecipe(
                recipe = recipe(type = RecipeType.MARINADE, sourceUrl = " "),
                ingredients = emptyList(),
                steps = (0..9).map { step(it, "Step ${it + 1}") } + step(10, "Mix well.  \n\nThen rest\nfor an hour."),
            ),
            zone,
        )

        markdown.contains("- **Type:** Marinade") shouldBe true
        markdown.contains("**Source:**") shouldBe false
        markdown.contains("11. Mix well.\n\n    Then rest\n    for an hour.\n") shouldBe true
    }

    @Test
    fun `a name is kept on one line and brackets in the photo text are escaped`() {
        val markdown = RecipeMarkdown.format(
            MarkdownRecipe(
                recipe = recipe(name = "Salad [green]\nwith  feta", type = RecipeType.SIDE),
                ingredients = listOf(line(0, "feta (optional)", optional = true)),
                steps = emptyList(),
                photoEntry = "photos/a.jpg",
            ),
            zone,
        )

        markdown.lines()[0] shouldBe "# Salad [green] with feta"
        markdown.lines()[2] shouldBe "![Salad \\[green\\] with feta](../photos/a.jpg)"
        markdown.contains("- **Type:** Side") shouldBe true
        // Already says optional, so it isn't added twice.
        markdown.contains("- feta (optional)\n") shouldBe true
    }

    @Test
    fun `glazes and dressings are labelled by type`() {
        for ((type, label) in listOf(RecipeType.GLAZE to "Glaze", RecipeType.DRESSING to "Dressing")) {
            val markdown = RecipeMarkdown.format(MarkdownRecipe(recipe(type = type), emptyList(), emptyList()), zone)
            markdown.contains("- **Type:** $label\n") shouldBe true
        }
    }

    @Test
    fun `durations read as minutes and hours`() {
        RecipeMarkdown.duration(0) shouldBe "0 min"
        RecipeMarkdown.duration(45) shouldBe "45 min"
        RecipeMarkdown.duration(60) shouldBe "1 h"
        RecipeMarkdown.duration(70) shouldBe "1 h 10 min"
        RecipeMarkdown.duration(125) shouldBe "2 h 5 min"
    }

    @Test
    fun `slugs are lowercase ascii with single hyphens`() {
        slugOf("Crème brûlée!") shouldBe "creme-brulee"
        slugOf("  Mom's  BEST -- Chili  ") shouldBe "mom-s-best-chili"
        slugOf("Smørrebrød & Straße") shouldBe "smorrebrod-strasse"
        slugOf("Œufs à la bœuf") shouldBe "oeufs-a-la-boeuf"
        slugOf("a/b\\c:d*e?f\"g<h>i|j") shouldBe "a-b-c-d-e-f-g-h-i-j"
    }

    @Test
    fun `a name with no letters or digits gets a fallback slug`() {
        slugOf("") shouldBe "recipe"
        slugOf("!!!") shouldBe "recipe"
        slugOf("寿司") shouldBe "recipe"
    }

    @Test
    fun `windows device names get a suffix`() {
        slugOf("Con") shouldBe "con-recipe"
        slugOf("NUL") shouldBe "nul-recipe"
        slugOf("com1") shouldBe "com1-recipe"
        slugOf("Console") shouldBe "console"
    }

    @Test
    fun `long names are cut without a trailing hyphen`() {
        val slug = slugOf("a".repeat(59) + " b" + "c".repeat(20))
        slug shouldBe "a".repeat(59)
        slugOf("x".repeat(100)) shouldHaveLength 60
    }

    @Test
    fun `repeated slugs are numbered in id order`() {
        val slugs = recipeSlugs(listOf(3L to "Soup", 1L to "Soup", 2L to "soup!", 4L to "Soup 2", 5L to "Stew"))

        slugs shouldBe mapOf(1L to "soup", 2L to "soup-2", 3L to "soup-3", 4L to "soup-2-2", 5L to "stew")
        slugs.values.toSet().shouldHaveSize(5)
        slugs.values.forEach { it shouldMatch Regex("[a-z0-9]+(-[a-z0-9]+)*") }
    }

    @Test
    fun `no recipes give no slugs`() {
        recipeSlugs(emptyList()) shouldBe emptyMap()
    }

    private infix fun String.shouldHaveLength(length: Int) = this.length shouldBe length
}

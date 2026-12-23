package com.asmahood.sous.engine.importer

import com.asmahood.sous.engine.model.RecipeType
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** [SeasoningComponents] (#391). */
class SeasoningComponentsTest {

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "For the marinade:|MARINADE",
            "For the Marinade|MARINADE",
            "Marinade|MARINADE",
            "MARINADE:|MARINADE",
            "Spice rub|SPICE_RUB",
            "For the dry rub:|SPICE_RUB",
            "For the spice mix:|SPICE_RUB",
            "Honey garlic sauce:|SAUCE",
            "For the honey-garlic sauce|SAUCE",
            "Sauce|SAUCE",
            "Glaze:|GLAZE",
            "For the dressing:|DRESSING",
            "Lemon vinaigrette:|DRESSING",
            "To make the sauce:|SAUCE",
            "## Marinade|MARINADE",
        ],
    )
    fun `a heading among the ingredients names its kind`(heading: String, type: RecipeType) {
        SeasoningComponents.typeOf(heading) shouldBe type
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "2 tbsp soy sauce",
            "Soy sauce:",
            "For the fish sauce:",
            "Hot sauce",
            "Honey garlic sauce",
            "For the salad:",
            "1 tsp dry rub",
            "Salt and pepper",
            "For the very best and most delicious homemade barbecue sauce ever:",
        ],
    )
    fun `an ingredient or other heading names no kind`(line: String) {
        SeasoningComponents.typeOf(line).shouldBeNull()
    }

    @Test
    fun `a trusted heading needs no colon or For`() {
        SeasoningComponents.typeOf("Honey garlic sauce", trusted = true) shouldBe RecipeType.SAUCE
        SeasoningComponents.typeOf("Make the marinade", trusted = true) shouldBe RecipeType.MARINADE
        SeasoningComponents.typeOf("Marinate the chicken", trusted = true).shouldBeNull()
        SeasoningComponents.typeOf("Soy sauce", trusted = true).shouldBeNull()
    }

    @Test
    fun `a bare kind is named after the dish, a named one keeps its name`() {
        SeasoningComponents.nameFor("Tandoori chicken", "For the marinade:") shouldBe "Tandoori chicken marinade"
        SeasoningComponents.nameFor("Wings", "honey garlic sauce:") shouldBe "Honey garlic sauce"
        SeasoningComponents.nameFor("", "Marinade") shouldBe "Marinade"
    }

    @Test
    fun `heading lines split the component out up to the next heading`() {
        val split = SeasoningComponents.fromLines(
            "Tandoori chicken",
            listOf(
                "1 kg chicken thighs",
                "For the marinade:",
                "200 g yoghurt",
                "2 tbsp garam masala",
                "For the salad:",
                "1 cucumber",
            ),
        )
        split.dishLines shouldBe listOf("1 kg chicken thighs", "For the salad:", "1 cucumber")
        split.component shouldBe ImportedComponent(
            RecipeType.MARINADE,
            "Tandoori chicken marinade",
            listOf("200 g yoghurt", "2 tbsp garam masala"),
        )
    }

    @Test
    fun `only the first kind is taken`() {
        val split = SeasoningComponents.fromLines(
            "Wings",
            listOf("1 kg wings", "Marinade:", "1 lemon", "Sauce:", "3 tbsp honey"),
        )
        split.component?.type shouldBe RecipeType.MARINADE
        split.component?.ingredientLines shouldBe listOf("1 lemon")
        split.dishLines shouldBe listOf("1 kg wings", "Sauce:", "3 tbsp honey")
    }

    @Test
    fun `nothing is taken when it would leave the dish no ingredients`() {
        val lines = listOf("For the marinade:", "200 g yoghurt", "1 lemon")
        SeasoningComponents.fromLines("Marinade", lines) shouldBe ComponentSplit(lines, null)
        val empty = listOf("1 kg chicken", "For the marinade:")
        SeasoningComponents.fromLines("Chicken", empty) shouldBe ComponentSplit(empty, null)
    }

    @Test
    fun `no heading, no component`() {
        val lines = listOf("1 kg chicken", "2 tbsp soy sauce")
        SeasoningComponents.fromLines("Chicken", lines) shouldBe ComponentSplit(lines, null)
    }

    @Test
    fun `a section named for the kind gives the component its steps`() {
        val component = ImportedComponent(RecipeType.MARINADE, "M", listOf("1 lemon"))
        val steps = listOf("Whisk the yoghurt and spices.", "Coat the chicken.", "Roast.")
        val (withSteps, left) = SeasoningComponents.withSteps(
            component,
            steps,
            listOf("Make the marinade" to listOf("Whisk the yoghurt and spices."), "Cook" to listOf("Coat the chicken.", "Roast.")),
        )
        withSteps.steps shouldBe listOf("Whisk the yoghurt and spices.")
        left shouldBe listOf("Coat the chicken.", "Roast.")
        SeasoningComponents.withSteps(component, steps, listOf("Cook" to steps)) shouldBe (component to steps)
    }
}

package com.asmahood.sous.engine.search

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class IngredientQueryTest {

    private fun expressions(text: String) = IngredientQuery.parse(text).matchExpressions()

    @Test
    fun `words are lowercased, accent-free and split on punctuation`() {
        IngredientQuery.words("  Jalapeño, Za'atar  ") shouldBe listOf("jalapeno", "za", "atar")
    }

    @Test
    fun `blank or punctuation-only text is empty`() {
        IngredientQuery.parse("   ").isEmpty shouldBe true
        IngredientQuery.parse("\"*-()").isEmpty shouldBe true
    }

    @Test
    fun `a plural word becomes its singular prefix`() {
        expressions("Tomatoes") shouldBe listOf("tomato*")
        expressions("scallions") shouldBe listOf("scallion*")
        expressions("peaches") shouldBe listOf("peach*")
        expressions("bay leaves") shouldBe listOf("bay*", "leaves* OR leaf*")
    }

    @Test
    fun `a singular word whose plural is not an extension also matches the plural`() {
        expressions("berry") shouldBe listOf("berry* OR berries*")
        expressions("Berries") shouldBe listOf("berry* OR berri*")
    }

    @Test
    fun `an -ies word also matches -ie and -i singulars`() {
        expressions("cookies") shouldBe listOf("cooki*")
        expressions("chilies") shouldBe listOf("chili*")
        expressions("brownies") shouldBe listOf("browni*")
        expressions("anchovies") shouldBe listOf("anchovy* OR anchovi*")
        expressions("pies") shouldBe listOf("pie*")
    }

    @Test
    fun `partial words stay prefixes`() {
        expressions("cor") shouldBe listOf("cor*")
        expressions("gre oni") shouldBe listOf("gre*", "oni*")
    }

    @Test
    fun `operator words are lowercased so they search as plain words`() {
        expressions("salt AND pepper") shouldBe listOf("salt*", "and*", "pepper*")
    }

    @Test
    fun `singular handles common ingredient plurals`() {
        mapOf(
            "tomatoes" to "tomato",
            "berries" to "berry",
            "anchovies" to "anchovy",
            "radishes" to "radish",
            "boxes" to "box",
            "glasses" to "glass",
            "eggs" to "egg",
            "cloves" to "clove",
            "sauces" to "sauce",
            "loaves" to "loaf",
            "peas" to "pea",
            "hummus" to "hummus",
            "asparagus" to "asparagus",
            "couscous" to "couscous",
            "molasses" to "molasses",
            "swiss" to "swiss",
            "kiwis" to "kiwi",
            "chilis" to "chili",
            "salamis" to "salami",
            "tomato" to "tomato",
        ).forEach { (word, singular) -> IngredientQuery.singular(word) shouldBe singular }
    }

    @Test
    fun `plural handles common ingredient singulars`() {
        mapOf(
            "berry" to "berries",
            "day" to "days",
            "peach" to "peaches",
            "leaf" to "leaves",
            "egg" to "eggs",
        ).forEach { (word, plural) -> IngredientQuery.plural(word) shouldBe plural }
    }

    @Test
    fun `too many words are cut off`() {
        IngredientQuery.parse((1..20).joinToString(" ") { "w$it" }).words.size shouldBe IngredientQuery.MAX_WORDS
    }

    @Test
    fun `name rank prefers names that start with the query`() {
        val query = IngredientQuery.parse("green on")
        query.nameRank("Green onion") shouldBe 0
        query.nameRank("Onion, green") shouldBe 1
        query.nameRank("Scallion") shouldBe 2
    }

    @Test
    fun `name rank folds plurals and case`() {
        IngredientQuery.parse("TOMATOES").nameRank("Tomato") shouldBe 0
        IngredientQuery.parse("tomatoes").nameRank("Canned tomatoes") shouldBe 1
    }
}

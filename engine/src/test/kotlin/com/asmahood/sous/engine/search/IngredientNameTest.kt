package com.asmahood.sous.engine.search

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class IngredientNameTest {

    private fun same(a: String, b: String) = IngredientName.same(a, b) to IngredientName.same(b, a)

    @Test
    fun `case, spacing, accents and punctuation are ignored`() {
        same("Green onion", "  green   ONION ") shouldBe (true to true)
        same("Jalapeño", "jalapeno") shouldBe (true to true)
        same("Za'atar", "za atar") shouldBe (true to true)
    }

    @Test
    fun `singular and plural forms are the same name`() {
        same("Tomato", "tomatoes") shouldBe (true to true)
        same("Cherry tomatoes", "cherry tomato") shouldBe (true to true)
        same("Mixed berries", "mixed berry") shouldBe (true to true)
        same("Peach", "peaches") shouldBe (true to true)
        same("Bay leaf", "bay leaves") shouldBe (true to true)
        same("Scallion", "scallions") shouldBe (true to true)
    }

    @Test
    fun `-ies plurals match -ie and -i singulars`() {
        same("Cookie", "cookies") shouldBe (true to true)
        same("Chili", "chilies") shouldBe (true to true)
    }

    @Test
    fun `different words, extra words or other order are different names`() {
        same("Tomato", "Tomatillo") shouldBe (false to false)
        same("Tomato", "Canned tomatoes") shouldBe (false to false)
        same("Onion green", "Green onion") shouldBe (false to false)
        same("Pea", "Peach") shouldBe (false to false)
    }

    @Test
    fun `blank names match nothing`() {
        same("", "") shouldBe (false to false)
        same("  - ", "") shouldBe (false to false)
    }
}

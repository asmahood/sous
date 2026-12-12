package com.asmahood.sous.engine.search

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class IngredientMatcherTest {

    private val catalog = mutableListOf<CatalogEntry>()
    private val names = mutableMapOf<Long, String>()

    private fun add(name: String, vararg aliases: String) {
        val id = names.size + 1L
        names[id] = name
        catalog += CatalogEntry(id, name, isAlias = false)
        aliases.forEach { catalog += CatalogEntry(id, it, isAlias = true) }
    }

    private fun best(text: String): String? = IngredientMatcher.match(text, catalog).bestId?.let(names::getValue)

    private fun confident(text: String): Boolean = IngredientMatcher.match(text, catalog).confident

    private fun ranked(text: String, limit: Int = IngredientMatcher.DEFAULT_LIMIT): List<String> =
        IngredientMatcher.match(text, catalog, limit).rankedIds.map(names::getValue)

    private fun standardCatalog() {
        add("Garlic", "garlic clove")
        add("Garlic powder")
        add("Onion", "yellow onion")
        add("Red onion")
        add("Green onion", "scallion", "spring onion")
        add("Onion powder")
        add("Egg")
        add("Olive oil", "evoo")
        add("Spinach")
        add("Basil", "fresh basil")
        add("Shredded coconut")
        add("Cheddar cheese")
        add("Jalapeño")
        add("Milk")
        add("Coconut milk")
    }

    @Test
    fun `the whole text matches a name or an alias`() {
        standardCatalog()
        best("garlic") shouldBe "Garlic"
        best("scallions") shouldBe "Green onion"
        best("Yellow Onions") shouldBe "Onion"
        best("jalapenos") shouldBe "Jalapeño"
        best("coconut milk") shouldBe "Coconut milk"
    }

    @Test
    fun `descriptor words are ignored`() {
        standardCatalog()
        best("large eggs") shouldBe "Egg"
        best("extra-large eggs") shouldBe "Egg"
        best("fresh chopped spinach") shouldBe "Spinach"
        best("shredded cheddar cheese") shouldBe "Cheddar cheese"
    }

    @Test
    fun `descriptors that are part of a name or alias still match`() {
        standardCatalog()
        best("shredded coconut") shouldBe "Shredded coconut"
        best("fresh basil") shouldBe "Basil"
    }

    @Test
    fun `a name ending at the head noun is the best match`() {
        standardCatalog()
        best("extra virgin olive oil") shouldBe "Olive oil"
        best("baby spinach") shouldBe "Spinach"
        best("sweet red onion") shouldBe "Red onion"
    }

    @Test
    fun `a name earlier in the text is only a candidate`() {
        standardCatalog()
        catalog.removeAll { names[it.ingredientId] == "Garlic powder" }
        best("garlic paste") shouldBe null
        ranked("garlic paste") shouldBe listOf("Garlic")
    }

    @Test
    fun `a one-word head noun after a word naming something else is only a candidate`() {
        standardCatalog()
        add("Salt")
        best("garlic salt") shouldBe null
        ranked("garlic salt") shouldBe listOf("Garlic", "Salt")
        best("cashew milk") shouldBe null
        ranked("cashew milk") shouldBe listOf("Milk")
        best("boneless baby spinach") shouldBe "Spinach"
    }

    @Test
    fun `an exact match beats a partial one`() {
        standardCatalog()
        best("garlic powder") shouldBe "Garlic powder"
        ranked("garlic powder") shouldBe listOf("Garlic powder", "Garlic")
        ranked("coconut milk") shouldBe listOf("Coconut milk", "Milk")
    }

    @Test
    fun `names holding every typed word are candidates`() {
        standardCatalog()
        ranked("onion") shouldBe listOf("Onion", "Green onion", "Onion powder", "Red onion")
        best("powder") shouldBe null
        ranked("powder") shouldBe listOf("Garlic powder", "Onion powder")
    }

    @Test
    fun `longer runs rank first, then names before aliases`() {
        add("Pepper")
        add("Bell pepper")
        add("Chili", "red pepper")
        ranked("red bell pepper") shouldBe listOf("Bell pepper", "Pepper")
        ranked("hot red pepper") shouldBe listOf("Chili", "Pepper")
    }

    @Test
    fun `an ingredient matched by its name and aliases is listed once`() {
        add("Green onion", "green onions", "scallion")
        ranked("green onion") shouldBe listOf("Green onion")
    }

    @Test
    fun `the list is cut to the limit`() {
        standardCatalog()
        ranked("onion", limit = 2) shouldBe listOf("Onion", "Green onion")
        ranked("onion", limit = 0) shouldBe emptyList()
    }

    @Test
    fun `blank or unknown text matches nothing`() {
        standardCatalog()
        IngredientMatcher.match("", catalog) shouldBe IngredientMatch(null, emptyList())
        IngredientMatcher.match(" , ", catalog) shouldBe IngredientMatch(null, emptyList())
        IngredientMatcher.match("dragonfruit", catalog) shouldBe IngredientMatch(null, emptyList())
        IngredientMatcher.match("large", catalog) shouldBe IngredientMatch(null, emptyList())
    }

    @Test
    fun `only whole-text and descriptor-free matches are confident`() {
        standardCatalog()
        // tier 0: the whole text is a name or an alias
        confident("scallions") shouldBe true
        confident("Garlic") shouldBe true
        confident("fresh basil") shouldBe true
        // tier 1: the text without descriptors
        confident("large eggs") shouldBe true
        confident("fresh chopped spinach") shouldBe true
        // tier 2: pre-selected by the head noun, but not confident
        best("extra virgin olive oil") shouldBe "Olive oil"
        confident("extra virgin olive oil") shouldBe false
        best("baby spinach") shouldBe "Spinach"
        confident("baby spinach") shouldBe false
        // tier 3: a run earlier in the text
        best("garlic paste") shouldBe null
        confident("garlic paste") shouldBe false
        // tier 4: a name holding every typed word
        ranked("cheddar") shouldBe listOf("Cheddar cheese")
        confident("cheddar") shouldBe false
        // nothing matches
        confident("dragonfruit") shouldBe false
        confident("") shouldBe false
    }
}

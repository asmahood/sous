package com.asmahood.sous.engine.units

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class PluralsTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
        "potato, potatoes", "tomato, tomatoes", "mango, mangoes",
        "leaf, leaves", "loaf, loaves", "half, halves", "knife, knives",
        "berry, berries", "tray, trays", "turkey, turkeys",
        "bunch, bunches", "radish, radishes", "squash, squashes", "glass, glasses", "box, boxes",
        "chili, chilies", "cookie, cookies", "pie, pies",
        "avocado, avocados", "kiwi, kiwis", "clove, cloves", "egg, eggs", "bulb, bulbs",
        "small can, small cans", "hot dog, hot dogs",
        "Potato, Potatoes", "Bulb, Bulbs", "Leaf, Leaves",
    )
    fun `plural follows the rules and the exceptions table`(word: String, plural: String) {
        Plurals.plural(word) shouldBe plural
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource("dozen", "molasses", "fish", "cloves", "potatoes", "leaves", "berries", "eggs", "small cans")
    fun `uncountable and already plural words stay as they are`(word: String) {
        Plurals.plural(word) shouldBe word
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
        "potatoes, potato", "tomatoes, tomato", "mangoes, mango", "leaves, leaf", "loaves, loaf",
        "berries, berry", "anchovies, anchovy", "cookies, cookie", "chilies, chili", "chilis, chili",
        "bunches, bunch", "radishes, radish", "glasses, glass", "boxes, box", "sizes, size",
        "sauces, sauce", "pies, pie", "eggs, egg", "turkeys, turkey", "small cans, small can",
        "asparagus, asparagus", "hummus, hummus", "glass, glass", "molasses, molasses", "dozen, dozen",
        "potato, potato", "Potatoes, Potato",
    )
    fun `singular reverses the plural`(word: String, singular: String) {
        Plurals.singular(word) shouldBe singular
    }

    @Test
    fun `seeded count units round trip through plural and singular`() {
        val seeded = listOf(
            // Each-unit names of seeded ingredients.
            "squash", "tin", "apple", "apricot", "can", "avocado", "bagel", "baguette", "banana", "cube", "carton",
            "beet", "loaf", "bun", "head", "melon", "jar", "carrot", "root", "stalk", "clementine", "ear", "tortilla",
            "cucumber", "egg", "eggplant", "bulb", "grapefruit", "pepper", "hot dog", "kiwi", "leek", "lemon", "lime",
            "mango", "naan", "nectarine", "onion", "orange", "papaya", "parsnip", "peach", "pear", "shell", "pineapple",
            "pita", "plantain", "plum", "pomegranate", "cap", "potato", "pumpkin", "radish", "tomato", "rutabaga",
            "shallot", "chili", "turnip", "watermelon", "zucchini",
            // Named units of seeded ingredients.
            "fillet", "bunch", "spear", "bag", "package", "slice", "box", "square", "leaf", "roast", "container",
            "pint", "link", "wheel", "block", "pod", "breast", "drumstick", "thigh", "stick", "tub", "date", "pickle",
            "dozen", "steak", "ball", "clove", "envelope", "knob", "log", "ring", "chop", "noodle", "lobster", "rack",
            "tenderloin", "bottle", "sprig", "pinch", "scallop", "star", "packet", "cutlet", "chicken", "turkey",
        )
        seeded.forEach { Plurals.singular(Plurals.plural(it)) shouldBe it }
    }

    @Test
    fun `a count reads singular up to one and plural above`() {
        Plurals.forCount("potato", 0.5) shouldBe "potato"
        Plurals.forCount("potato", 1.0) shouldBe "potato"
        Plurals.forCount("potato", 1.5) shouldBe "potatoes"
        Plurals.forCount("potato", 2.0) shouldBe "potatoes"
        Plurals.forCount("dozen", 3.0) shouldBe "dozen"
    }

    @Test
    fun `a stored plural wins over the rules`() {
        Plurals.forCount("cactus", 2.0, stored = "cacti") shouldBe "cacti"
        Plurals.forCount("cactus", 1.0, stored = "cacti") shouldBe "cactus"
        Plurals.forCount("potato", 2.0, stored = " ") shouldBe "potatoes"
    }

    @Test
    fun `a blank word comes back unchanged`() {
        Plurals.plural("") shouldBe ""
        Plurals.singular("small ") shouldBe "small "
    }
}

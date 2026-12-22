package com.asmahood.sous.engine.recipes

import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class IngredientLineParserTest {

    private fun parse(line: String) = IngredientLineParser.parse(line)

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            // line                                  | amount | max | unit  | ingredient          | note                   | optional
            "2 cloves garlic, minced                 | 2      |     | clove | garlic              | minced                 | false",
            "3 eggs                                  | 3      |     |       | eggs                |                        | false",
            "½ cup milk                              | 0.5    |     | cup   | milk                |                        | false",
            "1/2 cup milk                            | 0.5    |     | cup   | milk                |                        | false",
            "1 1/2 cups flour                        | 1.5    |     | cup   | flour               |                        | false",
            "1½ cups flour                           | 1.5    |     | cup   | flour               |                        | false",
            "1 ½ cups flour                          | 1.5    |     | cup   | flour               |                        | false",
            "1-1/2 cups flour                        | 1.5    |     | cup   | flour               |                        | false",
            "1.5 kg potatoes                         | 1.5    |     | kg    | potatoes            |                        | false",
            "500g flour                              | 500    |     | g     | flour               |                        | false",
            "1.5kg potatoes                          | 1.5    |     | kg    | potatoes            |                        | false",
            "2-3 tbsp oil                            | 2      | 3   | tbsp  | oil                 |                        | false",
            "2–3 tbsp oil                            | 2      | 3   | tbsp  | oil                 |                        | false",
            "2 — 3 tbsp oil                          | 2      | 3   | tbsp  | oil                 |                        | false",
            "2 to 3 tbsp oil                         | 2      | 3   | tbsp  | oil                 |                        | false",
            "½-1 tsp chili flakes                    | 0.5    | 1   | tsp   | chili flakes        |                        | false",
            "1 1/2 - 2 cups stock                    | 1.5    | 2   | cup   | stock               |                        | false",
            "2-3 eggs                                | 2      | 3   |       | eggs                |                        | false",
            "salt to taste                           |        |     |       | salt                |                        | false",
            "salt and pepper, to taste               |        |     |       | salt and pepper     |                        | false",
            "Salt, To Taste                          |        |     |       | Salt                |                        | false",
            "1 tsp salt, or to taste                 | 1      |     | tsp   | salt                |                        | false",
            "2 Tbsp butter                           | 2      |     | tbsp  | butter              |                        | false",
            "2 T butter                              | 2      |     | tbsp  | butter              |                        | false",
            "1 t salt                                | 1      |     | tsp   | salt                |                        | false",
            "2 cups of flour                         | 2      |     | cup   | flour               |                        | false",
            "a pinch of salt                         | 1      |     | pinch | salt                |                        | false",
            "an egg                                  | 1      |     |       | egg                 |                        | false",
            "A handful of basil                      | 1      |     | handful | basil             |                        | false",
            "1 (14 oz) can tomatoes, drained         | 1      |     | can   | tomatoes            | 14 oz; drained         | false",
            "1 cup parsley, chopped (optional)       | 1      |     | cup   | parsley             | chopped                | true",
            "1 cup parsley, optional                 | 1      |     | cup   | parsley             |                        | true",
            "2 tbsp capers (optional), rinsed        | 2      |     | tbsp  | capers              | rinsed                 | true",
            "fresh basil                             |        |     |       | fresh basil         |                        | false",
            "2 large onions, thinly sliced           | 2      |     |       | large onions        | thinly sliced          | false",
            "1 onion, peeled, diced                  | 1      |     |       | onion               | peeled, diced          | false",
            "0.25 lb. bacon                          | 0.25   |     | lb    | bacon               |                        | false",
            "3 Cloves Garlic                         | 3      |     | clove | Garlic              |                        | false",
            "1 bulb garlic                           | 1      |     | bulb  | garlic              |                        | false",
            "2 bulbs fennel, sliced                  | 2      |     | bulb  | fennel              | sliced                 | false",
            "2 sprigs thyme                          | 2      |     | sprig | thyme               |                        | false",
            "1 scoop protein powder                  | 1      |     | scoop | protein powder      |                        | false",
            "2 scoops whey isolate                   | 2      |     | scoop | whey isolate        |                        | false",
            "1 scoop of protein                      | 1      |     | scoop | protein             |                        | false",
            "   4    slices   bread   ,  toasted     | 4      |     | slice | bread               | toasted                | false",
            "2                                       | 2      |     |       | ''                  |                        | false",
            "2 cups                                  | 2      |     | cup   | ''                  |                        | false",
            "1/0 cup milk                            |        |     |       | 1/0 cup milk        |                        | false",
            "cup flour                               |        |     |       | cup flour           |                        | false",
            "3-in-1 seasoning                        |        |     |       | 3-in-1 seasoning    |                        | false",
            "1,5 kg potatoes                         | 1.5    |     | kg    | potatoes            |                        | false",
            "1,000 g flour                           | 1000   |     | g     | flour               |                        | false",
            "1,5-2 kg potatoes, peeled               | 1.5    | 2   | kg    | potatoes            | peeled                 | false",
            "a few sprigs thyme                      |        |     |       | a few sprigs thyme  |                        | false",
            "a couple of eggs                        |        |     |       | a couple of eggs    |                        | false",
            "A dozen eggs                            |        |     |       | A dozen eggs        |                        | false",
            "a little olive oil                      |        |     |       | a little olive oil  |                        | false",
            "1 tbsp chives (optional, for garnish)   | 1      |     | tbsp  | chives              | for garnish            | true",
            "salt (to taste)                         |        |     |       | salt                |                        | false",
            "1 onion, diced (about 1 cup)            | 1      |     |       | onion               | diced; about 1 cup     | false",
            "1 onion, diced (fine), rinsed           | 1      |     |       | onion               | diced; fine; rinsed    | false",
            "1 cup (about (2) handfuls) spinach      | 1      |     | cup   | spinach             | about (2) handfuls     | false",
            "1 cup (spinach                          | 1      |     | cup   | (spinach            |                        | false",
            "1 cup (a (b) spinach                    | 1      |     | cup   | (a (b) spinach      |                        | false",
            "1 cup spinach)                          | 1      |     | cup   | spinach)            |                        | false",
        ],
    )
    fun `splits a line into its parts`(
        line: String,
        amount: Double?,
        amountMax: Double?,
        unit: String?,
        ingredient: String,
        note: String?,
        optional: Boolean,
    ) {
        val parsed = parse(line)

        if (amount == null) parsed.amount.shouldBeNull() else parsed.amount.shouldNotBeNull() shouldBe (amount plusOrMinus 1e-9)
        if (amountMax == null) parsed.amountMax.shouldBeNull() else parsed.amountMax.shouldNotBeNull() shouldBe (amountMax plusOrMinus 1e-9)
        parsed.unit shouldBe unit
        parsed.ingredient shouldBe ingredient
        parsed.prepNote shouldBe note
        parsed.optional shouldBe optional
    }

    @ParameterizedTest(name = "{0} = {1}")
    @CsvSource(
        "½, 0.5", "⅓, 0.3333333333", "⅔, 0.6666666667", "¼, 0.25", "¾, 0.75",
        "⅕, 0.2", "⅖, 0.4", "⅗, 0.6", "⅘, 0.8", "⅙, 0.1666666667", "⅚, 0.8333333333",
        "⅛, 0.125", "⅜, 0.375", "⅝, 0.625", "⅞, 0.875",
        "2⅓, 2.3333333333", "3/4, 0.75", "10, 10", ".5, 0.5", "2.25, 2.25",
    )
    fun `reads every fraction glyph and number form`(written: String, expected: Double) {
        val parsed = parse("$written cup sugar")

        parsed.amount.shouldNotBeNull() shouldBe (expected plusOrMinus 1e-6)
        parsed.unit shouldBe "cup"
        parsed.ingredient shouldBe "sugar"
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "clove", "bulb", "can", "tin", "jar", "bottle", "package", "pkg", "packet", "bag", "box",
            "bunch", "head", "stalk", "rib", "sprig", "slice", "piece", "pinch", "dash",
            "handful", "sheet", "fillet", "stick", "cube", "drop", "knob", "ear", "container", "scoop",
        ],
    )
    fun `recognises each count unit, singular or plural`(unit: String) {
        val plural = when {
            unit == "box" || unit == "bunch" || unit == "pinch" || unit == "dash" -> "${unit}es"
            else -> "${unit}s"
        }

        parse("1 $unit thing").unit shouldBe unit
        parse("2 $plural thing").unit shouldBe unit
        parse("2 $plural thing").ingredient shouldBe "thing"
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
        "grams, g", "kilos, kg", "ounces, oz", "lbs, lb", "mL, ml", "litres, l",
        "teaspoons, tsp", "tablespoons, tbsp", "c, cup", "mg, mg",
    )
    fun `recognises global unit spellings`(written: String, symbol: String) {
        parse("2 $written stuff").unit shouldBe symbol
    }

    @Test
    fun `a blank line has an empty ingredient and nothing else`() {
        parse("   ") shouldBe ParsedIngredientLine(
            amount = null, amountMax = null, unit = null, ingredient = "", prepNote = null, optional = false,
        )
    }

    @Test
    fun `never throws and never has a unit without an amount`() = runTest {
        val pieces = Arb.choice(
            Arb.element(
                "1", "½", "1/2", "1 1/2", "2-3", "to", "a", "an", "cup", "cups", "T", "t", "of", ",", "(", ")",
                "optional", "to taste", "salt", "garlic", "-", "–", "/", "0", ".", "1.", "/0", " ", "", "⅞",
            ),
            Arb.string(0..6),
        )
        checkAll(500, Arb.list(pieces, 0..8)) { parts ->
            val parsed = parse(parts.joinToString(" "))
            if (parsed.amount == null) {
                parsed.unit.shouldBeNull()
                parsed.amountMax.shouldBeNull()
            }
        }
    }
}

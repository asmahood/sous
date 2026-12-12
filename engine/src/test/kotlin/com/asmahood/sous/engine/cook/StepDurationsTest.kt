package com.asmahood.sous.engine.cook

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class StepDurationsTest {

    /** The one duration in [text], as (its text, seconds, max seconds). */
    private fun only(text: String): Triple<String, Long, Long?> {
        val found = StepDurations.find(text)
        found shouldHaveSize 1
        val d = found.single()
        return Triple(text.substring(d.range), d.seconds, d.maxSeconds)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            // text                                | found            | seconds | max
            "Simmer 20 minutes.                    | 20 minutes       | 1200    |",
            "Cook for 1 minute                     | 1 minute         | 60      |",
            "Stir for 5 mins                       | 5 mins           | 300     |",
            "Whisk 2 min.                          | 2 min            | 120     |",
            "Rest 10 m                             | 10 m             | 600     |",
            "Sear 20min per side                   | 20min            | 1200    |",
            "Give it a 10-minute rest              | 10-minute        | 600     |",
            "Blend 30 seconds                      | 30 seconds       | 30      |",
            "Blend 1 second                        | 1 second         | 1       |",
            "Pulse 15 secs                         | 15 secs          | 15      |",
            "Pulse 10 sec                          | 10 sec           | 10      |",
            "Pulse 45 s                            | 45 s             | 45      |",
            "Braise 3 hours                        | 3 hours          | 10800   |",
            "Braise 1 hour                         | 1 hour           | 3600    |",
            "Braise 2 hrs                          | 2 hrs            | 7200    |",
            "Braise 1 hr.                          | 1 hr             | 3600    |",
            "Chill 4h                              | 4h               | 14400   |",
            "SIMMER 20 MINUTES                     | 20 MINUTES       | 1200    |",
        ],
    )
    fun `reads each unit`(text: String, found: String, seconds: Long, max: Long?) {
        only(text) shouldBe Triple(found, seconds, max)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Bake 1 hr 30 min                      | 1 hr 30 min                | 5400 |",
            "Roast 1 hour 20 minutes, then rest    | 1 hour 20 minutes          | 4800 |",
            "Roast 1 hour and 20 minutes           | 1 hour and 20 minutes      | 4800 |",
            "Knead 2 min 30 s                      | 2 min 30 s                 | 150  |",
            "Cook 1 hour 5 minutes 30 seconds      | 1 hour 5 minutes 30 seconds| 3930 |",
            "Bake 1 hr 10-20 min                   | 1 hr 10-20 min             | 4200 | 4800",
            "Simmer an hour and 15 minutes         | an hour and 15 minutes     | 4500 |",
        ],
    )
    fun `joins compounds`(text: String, found: String, seconds: Long, max: Long?) {
        only(text) shouldBe Triple(found, seconds, max)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Bake 1½ hours                         | 1½ hours         | 5400    |",
            "Bake 1 ½ hours                        | 1 ½ hours        | 5400    |",
            "Bake 1 1/2 hours                      | 1 1/2 hours      | 5400    |",
            "Bake 1-1/2 hours                      | 1-1/2 hours      | 5400    |",
            "Bake ½ hour                           | ½ hour           | 1800    |",
            "Bake 1/4 hour                         | 1/4 hour         | 900     |",
            "Bake 1.5 hours                        | 1.5 hours        | 5400    |",
            "Bake 1,5 hours                        | 1,5 hours        | 5400    |",
            "Microwave 2.5 min                     | 2.5 min          | 150     |",
            "Fry ⅓ minute                          | ⅓ minute         | 20      |",
        ],
    )
    fun `reads fractions and glyphs`(text: String, found: String, seconds: Long, max: Long?) {
        only(text) shouldBe Triple(found, seconds, max)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Simmer 10-15 minutes                  | 10-15 minutes    | 600     | 900",
            "Simmer 10–15 minutes                  | 10–15 minutes    | 600     | 900",
            "Simmer 10 — 15 minutes                | 10 — 15 minutes  | 600     | 900",
            "Simmer 10 to 15 minutes               | 10 to 15 minutes | 600     | 900",
            "Braise 1 to 2 hours                   | 1 to 2 hours     | 3600    | 7200",
            "Bake 1½-2 hours                       | 1½-2 hours       | 5400    | 7200",
            "Simmer 15-10 minutes                  | 15-10 minutes    | 900     |",
        ],
    )
    fun `reads ranges from their low end`(text: String, found: String, seconds: Long, max: Long?) {
        only(text) shouldBe Triple(found, seconds, max)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Simmer for an hour                    | an hour          | 3600    |",
            "Simmer for An Hour                    | An Hour          | 3600    |",
            "Rest for half an hour                 | half an hour     | 1800    |",
            "Stir for a minute                     | a minute         | 60      |",
            "Stir for half a minute                | half a minute    | 30      |",
        ],
    )
    fun `reads worded amounts`(text: String, found: String, seconds: Long, max: Long?) {
        only(text) shouldBe Triple(found, seconds, max)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "Preheat the oven to 350°F",
            "Grease a 9x13 pan",
            "Cut into 2 cm cubes",
            "Chill overnight",
            "Cook a few minutes",
            "Fry until golden",
            "Add 3 minced cloves",
            "Add 1 small onion",
            "Simmer 0 minutes",
            "Add 10 mL vinegar",
            "Cook for another hour",
            "Wait a minutes",
            "Split 1/0 hours",
        ],
    )
    fun `finds nothing in text without a duration`(text: String) {
        StepDurations.find(text).shouldBeEmpty()
    }

    @Test
    fun `finds nothing in empty text`() {
        StepDurations.find("").shouldBeEmpty()
    }

    @Test
    fun `finds several durations in order with their ranges`() {
        val text = "20 minutes covered, then 5 min uncovered and rest 1 hour"
        val found = StepDurations.find(text)

        found.map { text.substring(it.range) } shouldBe listOf("20 minutes", "5 min", "1 hour")
        found.map { it.seconds } shouldBe listOf(1200L, 300L, 3600L)
        found.first().range shouldBe 0..9
        found.last().range.last shouldBe text.lastIndex
    }

    @Test
    fun `units going up stay separate`() {
        val text = "Bake 20 minutes 1 hour"

        StepDurations.find(text).map { text.substring(it.range) } shouldBe listOf("20 minutes", "1 hour")
    }

    @Test
    fun `a unit at both ends of a range gives two durations`() {
        val text = "Bake 45 minutes to 1 hour"

        StepDurations.find(text).map { it.seconds } shouldBe listOf(2700L, 3600L)
    }

    @Test
    fun `a gap other than spaces or and keeps parts separate`() {
        val text = "Bake 1 hour, 20 minutes"

        StepDurations.find(text).map { it.seconds } shouldBe listOf(3600L, 1200L)
    }
}

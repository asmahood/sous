package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.units.QuantityText
import kotlin.math.roundToLong

/**
 * A duration written in a step, such as "simmer 20 minutes".
 *
 * A range ("10-15 minutes") has [maxSeconds] as its high end, and its timer starts
 * at the low end, [seconds].
 */
data class StepDuration(
    /** Where the duration is in the step text, from its first number to its last unit. */
    val range: IntRange,
    /** The length, or the low end of a range. */
    val seconds: Long,
    /** The high end of a range; null when the duration isn't a range. */
    val maxSeconds: Long?,
)

/**
 * Finds the durations in a step's text so cook mode can offer each one as a timer.
 *
 * Reads:
 * - a number and a unit: seconds/second/secs/sec/s, minutes/minute/mins/min/m and
 *   hours/hour/hrs/hr/h, with a space, nothing or a hyphen between them ("20 min",
 *   "20min", "a 10-minute rest")
 * - fractions and glyphs ("1½ hours", "1 1/2 hours", "½ hour", "1.5 hours")
 * - ranges with "-", "–", "—" or "to" ("10-15 minutes", "1 to 2 hours")
 * - compounds, going from larger units to smaller ("1 hour 20 minutes",
 *   "1 hr and 30 min")
 * - "an hour", "half an hour", "a minute" and "half a minute"
 *
 * Doesn't read temperatures ("350°F"), sizes ("9x13 pan", "2 cm"), or vague times
 * ("overnight", "a few minutes", "until golden"). A range with a unit at both ends
 * ("45 minutes to 1 hour") comes back as two durations.
 */
object StepDurations {

    private enum class TimeUnit(val seconds: Long) { HOUR(3600), MINUTE(60), SECOND(1) }

    private val units = mapOf(
        TimeUnit.HOUR to listOf("hours", "hour", "hrs", "hr", "h"),
        TimeUnit.MINUTE to listOf("minutes", "minute", "mins", "min", "m"),
        TimeUnit.SECOND to listOf("seconds", "second", "secs", "sec", "s"),
    )

    private val unitByWord = units.flatMap { (unit, words) -> words.map { it to unit } }.toMap()

    /** Longest spellings first, so "mins" isn't read as "m". */
    private val unitWord = unitByWord.keys.sortedByDescending { it.length }.joinToString("|")

    private val quantity = QuantityText.pattern

    /** One number (or range) and its unit, or a worded amount. Never starts inside a word or number. */
    private val partPattern = Regex(
        """(?<![\p{L}\d.,/])(?:""" +
            """(?<halfHour>half\s+an\s+hour)|(?<anHour>an\s+hour)|""" +
            """(?<halfMinute>half\s+a\s+minute)|(?<aMinute>a\s+minute)|""" +
            """(?<low>$quantity)(?:(?:\s*[-–—]\s*|\s+to\s+)(?<high>$quantity))?(?:\s*|-)(?<unit>$unitWord)""" +
            """)(?!\p{L})""",
        RegexOption.IGNORE_CASE,
    )

    /** What may sit between the parts of a compound: nothing, spaces or "and". */
    private val compoundGap = Regex("""\s*|\s+and\s+""", RegexOption.IGNORE_CASE)

    private class Part(val range: IntRange, val unit: TimeUnit, val low: Double, val high: Double?)

    /** The durations in [text], in order and not overlapping. */
    fun find(text: String): List<StepDuration> {
        val groups = mutableListOf<MutableList<Part>>()
        for (part in partPattern.findAll(text).mapNotNull(::toPart)) {
            val last = groups.lastOrNull()?.last()
            val joins = last != null &&
                part.unit > last.unit &&
                compoundGap.matches(text.substring(last.range.last + 1, part.range.first))
            if (joins) groups.last() += part else groups += mutableListOf(part)
        }
        return groups.mapNotNull(::toDuration)
    }

    private fun toPart(match: MatchResult): Part? {
        val groups = match.groups
        return when {
            groups["halfHour"] != null -> Part(match.range, TimeUnit.HOUR, 0.5, null)
            groups["anHour"] != null -> Part(match.range, TimeUnit.HOUR, 1.0, null)
            groups["halfMinute"] != null -> Part(match.range, TimeUnit.MINUTE, 0.5, null)
            groups["aMinute"] != null -> Part(match.range, TimeUnit.MINUTE, 1.0, null)
            else -> {
                val low = QuantityText.value(groups["low"]!!.value) ?: return null
                val high = groups["high"]?.let { QuantityText.value(it.value) ?: return null }
                val unit = unitByWord.getValue(groups["unit"]!!.value.lowercase())
                Part(match.range, unit, low, high)
            }
        }
    }

    private fun toDuration(parts: List<Part>): StepDuration? {
        val seconds = parts.sumOf { it.low * it.unit.seconds }.roundToLong()
        if (seconds <= 0) return null
        val maxSeconds = if (parts.any { it.high != null }) {
            parts.sumOf { (it.high ?: it.low) * it.unit.seconds }.roundToLong().takeIf { it > seconds }
        } else {
            null
        }
        return StepDuration(parts.first().range.first..parts.last().range.last, seconds, maxSeconds)
    }
}

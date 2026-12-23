package com.asmahood.sous.ui.suggest

import com.asmahood.sous.ai.AiRecipeDraft

/**
 * The times a suggested dish's steps state (#406), so a total AI rounded down ("15 min" for rice
 * cooked until very soft) isn't trusted over its own steps. Only explicit durations count ("for 30
 * minutes", "1½ hours", "10–15 min" at the low end, "an hour"); a sentence about marinating (that's
 * marinate hours) or done meanwhile (side by side) doesn't. Nothing is guessed for an unstated step.
 */
object StepTimes {

    /** The minutes [steps] state, added up; 0 when none. */
    fun stated(steps: List<String>): Int = steps
        .flatMap { it.split(SENTENCE) }
        .map { it.trim().lowercase() }
        .filterNot { sentence -> "marinat" in sentence || "meanwhile" in sentence || sentence.startsWith("while ") }
        .sumOf(::minutesIn)

    /**
     * [draft] with its time raised to what its steps state, when that is more: the total when AI gave
     * only one, else the cook time (the prep kept).
     */
    fun floor(draft: AiRecipeDraft): AiRecipeDraft {
        val stated = stated(draft.steps)
        val total = draft.totalMinutes() ?: 0
        return when {
            stated <= total -> draft
            draft.minutes != null -> draft.copy(minutes = stated)
            else -> draft.copy(cookMinutes = stated - (draft.prepMinutes ?: 0))
        }
    }

    private fun minutesIn(sentence: String): Int {
        val counted = DURATION.findAll(sentence).sumOf { match ->
            val amount = number(match.groupValues[1]) ?: return@sumOf 0.0
            val unit = match.groupValues[3]
            if (unit.startsWith("h")) amount * MINUTES_PER_HOUR else amount
        }
        val words = when {
            "half an hour" in sentence -> HALF_HOUR
            AN_HOUR.containsMatchIn(sentence) -> MINUTES_PER_HOUR.toInt()
            else -> 0
        }
        return counted.toInt() + words
    }

    /** "15", "1.5", "1,5", "1½", "½". */
    private fun number(text: String): Double? {
        val tidy = text.replace(" ", "").replace(',', '.')
        return if (tidy.endsWith("½")) (tidy.dropLast(1).toDoubleOrNull() ?: 0.0) + 0.5 else tidy.toDoubleOrNull()
    }

    private const val MINUTES_PER_HOUR = 60.0
    private const val HALF_HOUR = 30

    private val SENTENCE = Regex("[.;!?]\\s+|[.;!?]$")

    /** An amount, an optional range end (ignored: the low end counts) and a unit. */
    private val DURATION = Regex(
        "(\\d+(?:[.,]\\d+)?\\s*½?|½)(\\s*(?:-|–|to)\\s*\\d+(?:[.,]\\d+)?\\s*½?)?\\s*(hours?|hrs?|h|minutes?|mins?)\\b",
    )

    /** "an hour" or "1 hour"'s word form, not "half an hour". */
    private val AN_HOUR = Regex("\\b(an|one) hour\\b")
}

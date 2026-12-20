package com.asmahood.sous.data.substitution

import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.engine.model.SubstitutionSource
import kotlinx.coroutines.flow.Flow

/** An amount of an ingredient: one side of a substitution. */
data class SubstitutionAmount(val ingredientId: Long, val amount: Double, val unit: String)

/**
 * What the user enters to add or edit a substitution: [original] (e.g. 1 cup buttermilk) can be
 * replaced by all of [parts] together (e.g. 1 cup milk + 1 tbsp lemon juice).
 */
data class SubstitutionDraft(
    val original: SubstitutionAmount,
    val parts: List<SubstitutionAmount>,
    val note: String? = null,
    /** Also works in reverse. */
    val twoWay: Boolean = false,
)

/** Why a [SubstitutionDraft] can't be saved. */
enum class SubstitutionProblem {
    /** The original amount isn't a number above zero. */
    ORIGINAL_AMOUNT,

    /** A part's amount isn't a number above zero. */
    PART_AMOUNT,

    NO_PARTS,

    /** A part is the ingredient being replaced. */
    PART_IS_ORIGINAL,

    /** The original's or a part's unit is blank. */
    BLANK_UNIT,
}

/** Everything that stops the draft being saved; empty if it can be. */
fun SubstitutionDraft.problems(): Set<SubstitutionProblem> = buildSet {
    if (!original.amount.isPositive()) add(SubstitutionProblem.ORIGINAL_AMOUNT)
    if (parts.any { !it.amount.isPositive() }) add(SubstitutionProblem.PART_AMOUNT)
    if (parts.isEmpty()) add(SubstitutionProblem.NO_PARTS)
    if (parts.any { it.ingredientId == original.ingredientId }) add(SubstitutionProblem.PART_IS_ORIGINAL)
    if (original.unit.isBlank() || parts.any { it.unit.isBlank() }) add(SubstitutionProblem.BLANK_UNIT)
}

private fun Double.isPositive() = isFinite() && this > 0.0

/** An amount of a named ingredient, as shown. */
data class NamedAmount(val ingredientId: Long, val name: String, val amount: Double, val unit: String)

/** A substitution as it shows on one ingredient's screen. */
data class IngredientSubstitution(
    val id: Long,
    val original: NamedAmount,
    val parts: List<NamedAmount>,
    val note: String?,
    val twoWay: Boolean,
    /** [SubstitutionSource.SEED] until the user edits it. */
    val source: SubstitutionSource,
    /** It came with the app (even if since edited): deleting it hides it, and it can be restored. */
    val seeded: Boolean,
    /**
     * A two-way substitution shown from its only part's side: [original] is the stored part and
     * the single part is the stored original.
     */
    val reversed: Boolean,
)

/** The substitutions shown on an ingredient's screen. */
data class IngredientSubstitutions(
    val substitutions: List<IngredientSubstitution>,
    /** Seeded ones the user hid that would show here; `restoreHidden` brings them back. */
    val hiddenSeeded: Int,
)

sealed interface SaveSubstitutionResult {
    data object Saved : SaveSubstitutionResult

    data object NotFound : SaveSubstitutionResult
}

sealed interface DeleteSubstitutionResult {
    /** The user's own substitution was deleted; pass this to `undoDelete` to put it back. */
    class Deleted internal constructor(
        internal val substitution: SubstitutionEntity,
        internal val parts: List<SubstitutionPartEntity>,
    ) : DeleteSubstitutionResult

    /** A seeded substitution was hidden rather than deleted, so the seed doesn't add it back. */
    data class Hidden(val id: Long) : DeleteSubstitutionResult

    data object NotFound : DeleteSubstitutionResult
}

/**
 * Substitutions: an amount of one ingredient replaced by amounts of one or more others. Some are
 * seeded (they have a seed key); the user can add their own and edit or delete any.
 *
 * [create] and [update] throw [IllegalArgumentException] if the draft has [problems]; units are
 * trimmed and a blank note is stored as none.
 */
interface SubstitutionRepository {

    /**
     * What shows on [ingredientId]'s screen: substitutions that replace it, then two-way ones whose
     * only part it is, shown reversed. Hidden ones are left out and counted if seeded.
     */
    fun observeFor(ingredientId: Long): Flow<IngredientSubstitutions>

    /** Adds the user's own substitution and returns its id. */
    suspend fun create(draft: SubstitutionDraft): Long

    /**
     * Adds an AI suggestion ([SubstitutionSource.AI]) and returns its id (#50 AC3). Saved, it is
     * like the user's own: matching uses it and it shows on the ingredient's screen. A [oneOff] is
     * used only where it is picked; before adding one, the one-offs no meal uses are deleted,
     * except [keep] (the picks still shown somewhere).
     */
    suspend fun createFromAi(draft: SubstitutionDraft, oneOff: Boolean, keep: Set<Long> = emptySet()): Long

    /**
     * Replaces the substitution with [draft]. A seeded one becomes the user's
     * ([SubstitutionSource.USER]) and keeps its seed key, so seed updates leave it alone.
     */
    suspend fun update(id: Long, draft: SubstitutionDraft): SaveSubstitutionResult

    /**
     * Deletes the user's own substitution, or hides a seeded one (edited or not). Planned meals that
     * picked a deleted one go back to the in-stock default; undoing the delete doesn't restore that.
     */
    suspend fun delete(id: Long): DeleteSubstitutionResult

    /**
     * Reverses [deleted]: puts a deleted substitution back as it was (same id) or un-hides a hidden
     * one. Returns false if it can't, e.g. an ingredient it uses has since been deleted.
     */
    suspend fun undoDelete(deleted: DeleteSubstitutionResult): Boolean

    /** Un-hides the hidden seeded substitutions that would show on [ingredientId]'s screen. Returns how many. */
    suspend fun restoreHidden(ingredientId: Long): Int
}

package com.asmahood.sous.ui.tags

/** Which list a row belongs to. */
enum class TagKind { CUISINE, TAG }

/** A custom cuisine or a tag, as the screen lists it. */
data class NameRow(val id: Long, val name: String)

/** The dialog open over the list, if any. */
sealed interface TagDialog {
    val kind: TagKind
    val row: NameRow

    /** Editing [row]'s name; [text] is what's typed. */
    data class Rename(override val kind: TagKind, override val row: NameRow, val text: String) : TagDialog {
        /** The typed name as it would be stored: trimmed, runs of whitespace as one space. */
        val newName: String get() = text.trim().replace(WHITESPACE, " ")

        /** Not blank and not the current name (a change of case counts). */
        val canSave: Boolean get() = newName.isNotEmpty() && newName != row.name
    }

    /** [text] names [into], which already exists: asks whether to merge [row] into it. */
    data class ConfirmMerge(
        override val kind: TagKind,
        override val row: NameRow,
        val into: NameRow,
        val text: String,
    ) : TagDialog

    /** Asks before deleting [row]; [recipeCount] is null until it's loaded. */
    data class Delete(override val kind: TagKind, override val row: NameRow, val recipeCount: Int? = null) : TagDialog
}

/** Something that didn't work, shown once as a snackbar. */
sealed interface TagMessage {
    val name: String

    data class RenameFailed(override val name: String) : TagMessage

    data class DeleteFailed(override val name: String) : TagMessage
}

data class CuisinesAndTagsUiState(
    val isLoaded: Boolean = false,
    /** Custom cuisines only; seeded ones can't be changed. */
    val cuisines: List<NameRow> = emptyList(),
    val tags: List<NameRow> = emptyList(),
    val dialog: TagDialog? = null,
)

private val WHITESPACE = Regex("\\s+")

package com.asmahood.sous.ui.tags

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.tag.DeleteResult
import com.asmahood.sous.data.tag.MergeResult
import com.asmahood.sous.data.tag.RenameResult
import com.asmahood.sous.data.tag.TagRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Renames, merges and deletes custom cuisines and free-form tags. */
@HiltViewModel
class CuisinesAndTagsViewModel @Inject constructor(
    private val repository: TagRepository,
) : ViewModel() {

    private val dialog = MutableStateFlow<TagDialog?>(null)

    val uiState: StateFlow<CuisinesAndTagsUiState> = combine(
        repository.observeCuisines(),
        repository.observeTags(),
        dialog,
    ) { cuisines, tags, dialog ->
        CuisinesAndTagsUiState(
            isLoaded = true,
            cuisines = cuisines.filterNot { it.isSeeded }.map { NameRow(it.id, it.name) },
            tags = tags.map { NameRow(it.id, it.name) },
            dialog = dialog,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), CuisinesAndTagsUiState())

    private val _messages = Channel<TagMessage>(Channel.BUFFERED)
    val messages: Flow<TagMessage> = _messages.receiveAsFlow()

    /** The rename, merge or delete in flight; a second tap while it runs is ignored. */
    private var writing: Job? = null

    fun startRename(kind: TagKind, row: NameRow) {
        dialog.value = TagDialog.Rename(kind, row, row.name)
    }

    fun onRenameTextChange(text: String) {
        dialog.update { if (it is TagDialog.Rename) it.copy(text = text) else it }
    }

    fun saveRename() {
        val rename = dialog.value as? TagDialog.Rename ?: return
        if (!rename.canSave) return
        write(rename, failure = TagMessage.RenameFailed(rename.row.name)) {
            when (val result = rename(rename.kind, rename.row.id, rename.newName)) {
                RenameResult.Renamed -> null
                is RenameResult.NameTaken -> TagDialog.ConfirmMerge(rename.kind, rename.row, result.existing, rename.text)
                RenameResult.NotFound, RenameResult.Seeded -> throw WriteFailed()
            }
        }
    }

    fun confirmMerge() {
        val merge = dialog.value as? TagDialog.ConfirmMerge ?: return
        write(merge, failure = TagMessage.RenameFailed(merge.row.name)) {
            val result = when (merge.kind) {
                TagKind.CUISINE -> repository.mergeCuisine(fromId = merge.row.id, intoId = merge.into.id)
                TagKind.TAG -> repository.mergeTag(fromId = merge.row.id, intoId = merge.into.id)
            }
            if (result != MergeResult.Merged) throw WriteFailed()
            null
        }
    }

    /** Back to editing the name, with what was typed. */
    fun cancelMerge() {
        dialog.update { if (it is TagDialog.ConfirmMerge) TagDialog.Rename(it.kind, it.row, it.text) else it }
    }

    fun startDelete(kind: TagKind, row: NameRow) {
        val delete = TagDialog.Delete(kind, row)
        dialog.value = delete
        viewModelScope.launch {
            val count = try {
                when (kind) {
                    TagKind.CUISINE -> repository.countRecipesWithCuisine(row.id)
                    TagKind.TAG -> repository.countRecipesWithTag(row.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                dialog.compareAndSet(delete, null)
                _messages.send(TagMessage.DeleteFailed(row.name))
                return@launch
            }
            dialog.compareAndSet(delete, delete.copy(recipeCount = count))
        }
    }

    fun confirmDelete() {
        val delete = dialog.value as? TagDialog.Delete ?: return
        if (delete.recipeCount == null) return
        write(delete, failure = TagMessage.DeleteFailed(delete.row.name)) {
            val result = when (delete.kind) {
                TagKind.CUISINE -> repository.deleteCuisine(delete.row.id)
                TagKind.TAG -> repository.deleteTag(delete.row.id)
            }
            if (result != DeleteResult.Deleted) throw WriteFailed()
            null
        }
    }

    fun dismissDialog() {
        dialog.value = null
    }

    /**
     * Runs [block] for the open dialog [from] and shows the dialog it returns (null closes it). A
     * failure closes the dialog and shows [failure]. If the dialog was closed or moved to another row
     * meanwhile, it's left alone.
     */
    private fun write(from: TagDialog, failure: TagMessage, block: suspend () -> TagDialog?) {
        if (writing?.isActive == true) return
        writing = viewModelScope.launch {
            val next = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // WriteFailed, or the database refusing the change.
                dialog.update { if (it.isFor(from)) null else it }
                _messages.send(failure)
                return@launch
            }
            dialog.update { if (it.isFor(from)) next else it }
        }
    }

    private fun TagDialog?.isFor(other: TagDialog) = this != null && kind == other.kind && row == other.row

    private suspend fun rename(kind: TagKind, id: Long, name: String): RenameResult<NameRow> =
        when (kind) {
            TagKind.CUISINE -> repository.renameCuisine(id, name).map { NameRow(it.id, it.name) }
            TagKind.TAG -> repository.renameTag(id, name).map { NameRow(it.id, it.name) }
        }

    private inline fun <T> RenameResult<T>.map(transform: (T) -> NameRow): RenameResult<NameRow> =
        when (this) {
            is RenameResult.NameTaken -> RenameResult.NameTaken(transform(existing))
            RenameResult.Renamed -> RenameResult.Renamed
            RenameResult.NotFound -> RenameResult.NotFound
            RenameResult.Seeded -> RenameResult.Seeded
        }

    /** The repository said no (the item changed underneath the screen). */
    private class WriteFailed : Exception()

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

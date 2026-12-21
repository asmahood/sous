package com.asmahood.sous.ui.importer

import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.asmahood.sous.R
import com.asmahood.sous.ai.gemini.GeminiNoticeDialog
import com.asmahood.sous.ui.theme.SousTheme

/** What the Import from photos sheet's controls do. */
internal data class PhotoImportActions(
    val onTakePhoto: () -> Unit = {},
    val onChoosePhotos: () -> Unit = {},
    val onRemovePage: (Int) -> Unit = {},
    /** Read recipe, and Try again. */
    val onRead: () -> Unit = {},
    /** Cancel while reading: back to the pages. */
    val onCancel: () -> Unit = {},
    /** Enter it myself, after a failed read. */
    val onEnterManually: () -> Unit = {},
    /** Close, or the sheet dismissed. */
    val onDismiss: () -> Unit = {},
    val onNoticeAccept: () -> Unit = {},
    val onNoticeDismiss: () -> Unit = {},
)

/**
 * Shows [viewModel]'s Import from photos sheet while it's open, with the photo picker and camera
 * behind its buttons and the cloud AI's data notice over it when it asks, and opens the recipe form
 * with the token of a recipe read, or of an empty one to enter by hand ([onOpenForm]).
 *
 * The photo picker needs no storage permission, and the camera app (ACTION_IMAGE_CAPTURE) needs no
 * CAMERA permission from us, as the manifest doesn't declare it.
 */
@Composable
fun PhotoImportHost(viewModel: PhotoImportViewModel, onOpenForm: (String) -> Unit) {
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val currentOnOpenForm by rememberUpdatedState(onOpenForm)
    LaunchedEffect(viewModel) { viewModel.openForm.collect { currentOnOpenForm(it) } }
    val room = (sheet as? PhotoImportSheet.Pages)?.room ?: PhotoImportSheet.MAX_PAGES
    // The multiple picker takes at least 2; with one page left, the single picker is used.
    val multipleContract = remember(room) { ActivityResultContracts.PickMultipleVisualMedia(room.coerceAtLeast(2)) }
    val pickPages = rememberLauncherForActivityResult(multipleContract) { viewModel.onPagesPicked(it) }
    val pickPage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        viewModel.onPagesPicked(listOfNotNull(uri))
    }
    val takePage = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { viewModel.onPageTaken(it) }
    val packageManager = LocalContext.current.packageManager
    val canTakePhoto = remember(packageManager) { packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    sheet?.let {
        PhotoImportSheetView(
            sheet = it,
            notice = notice,
            canTakePhoto = canTakePhoto,
            actions = PhotoImportActions(
                onTakePhoto = {
                    try {
                        takePage.launch(viewModel.captureUri())
                    } catch (e: ActivityNotFoundException) {
                        viewModel.onCameraUnavailable()
                    }
                },
                onChoosePhotos = {
                    val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    if (room > 1) pickPages.launch(request) else pickPage.launch(request)
                },
                onRemovePage = viewModel::onRemovePage,
                onRead = viewModel::onRead,
                onCancel = viewModel::onCancel,
                onEnterManually = viewModel::onEnterManually,
                onDismiss = viewModel::onDismiss,
                onNoticeAccept = viewModel::onNoticeAccept,
                onNoticeDismiss = viewModel::onNoticeDismiss,
            ),
        )
    }
}

/**
 * The Import from photos sheet (#17 AC1, AC5): the pages taken or picked, with Read recipe; then
 * the read running with Cancel; or what went wrong, with Try again and Enter it myself. With
 * [notice], the cloud AI's one-time data notice shows over it. Dismissing it cancels a running read.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhotoImportSheetView(
    sheet: PhotoImportSheet,
    notice: Boolean,
    canTakePhoto: Boolean,
    actions: PhotoImportActions,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = actions.onDismiss, sheetState = sheetState) {
        PhotoImportContent(sheet, canTakePhoto, actions)
    }
    if (notice) GeminiNoticeDialog(onTurnOn = actions.onNoticeAccept, onNotNow = actions.onNoticeDismiss)
}

@Composable
private fun PhotoImportContent(sheet: PhotoImportSheet, canTakePhoto: Boolean, actions: PhotoImportActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.photo_import_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        when (sheet) {
            is PhotoImportSheet.Pages -> Pages(sheet, canTakePhoto, actions)
            is PhotoImportSheet.Asking -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            sheet.model?.let { stringResource(R.string.photo_import_asking, it) }
                                ?: stringResource(R.string.photo_import_asking_ai),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            stringResource(R.string.recipe_ai_substitute_asking_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Buttons { TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_cancel)) } }
            }
            PhotoImportSheet.Failed -> Retry(stringResource(R.string.photo_import_failed), actions)
            is PhotoImportSheet.Unavailable ->
                Retry(stringResource(sheet.reason ?: R.string.photo_import_unavailable), actions)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Pages(sheet: PhotoImportSheet.Pages, canTakePhoto: Boolean, actions: PhotoImportActions) {
    Text(
        stringResource(R.string.photo_import_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (sheet.pages.isNotEmpty()) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            itemsIndexed(sheet.pages) { index, page -> PageThumbnail(index, page, onRemove = { actions.onRemovePage(index) }) }
        }
    }
    when {
        sheet.adding -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.photo_import_adding), style = MaterialTheme.typography.bodyMedium)
        }
        sheet.problem != null -> Text(
            stringResource(
                when (sheet.problem) {
                    PhotoImportSheet.PageProblem.UNREADABLE -> R.string.photo_import_unreadable
                    PhotoImportSheet.PageProblem.NO_CAMERA -> R.string.recipe_msg_camera_unavailable
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        sheet.room == 0 -> Text(
            pluralStringResource(R.plurals.photo_import_full, PhotoImportSheet.MAX_PAGES, PhotoImportSheet.MAX_PAGES),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val canAdd = sheet.room > 0 && !sheet.adding
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (canTakePhoto) {
            OutlinedButton(onClick = actions.onTakePhoto, enabled = canAdd) {
                Icon(painterResource(R.drawable.ic_photo_camera), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.photo_import_take), modifier = Modifier.padding(start = 8.dp))
            }
        }
        OutlinedButton(onClick = actions.onChoosePhotos, enabled = canAdd) {
            Icon(painterResource(R.drawable.ic_image), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.photo_import_choose), modifier = Modifier.padding(start = 8.dp))
        }
    }
    Buttons {
        TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.action_cancel)) }
        Button(onClick = actions.onRead, enabled = sheet.pages.isNotEmpty() && !sheet.adding) {
            Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.photo_import_read), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun PageThumbnail(index: Int, page: ByteArray, onRemove: () -> Unit) {
    Box(Modifier.testTag(PHOTO_IMPORT_PAGE_TAG)) {
        AsyncImage(
            model = page,
            contentDescription = stringResource(R.string.photo_import_page, index + 1),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(width = 96.dp, height = 128.dp)
                .clip(MaterialTheme.shapes.small),
        )
        FilledTonalIconButton(
            onClick = onRemove,
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(28.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.photo_import_remove_page, index + 1),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun Retry(text: String, actions: PhotoImportActions) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
    Buttons {
        TextButton(onClick = actions.onEnterManually) { Text(stringResource(R.string.photo_import_manual)) }
        TextButton(onClick = actions.onRead) { Text(stringResource(R.string.recipe_ai_substitute_try_again)) }
    }
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { content() }
}

internal const val PHOTO_IMPORT_PAGE_TAG = "photo_import_page"

@Preview
@Composable
private fun PhotoImportPagesPreview() {
    SousTheme(darkTheme = true) {
        Column { PhotoImportContent(PhotoImportSheet.Pages(emptyList()), canTakePhoto = true, PhotoImportActions()) }
    }
}

@Preview
@Composable
private fun PhotoImportFailedPreview() {
    SousTheme(darkTheme = true) {
        Column { PhotoImportContent(PhotoImportSheet.Failed, canTakePhoto = true, PhotoImportActions()) }
    }
}

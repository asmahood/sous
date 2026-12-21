package com.asmahood.sous.ui.recipes

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.asmahood.sous.R
import com.asmahood.sous.ui.ingredient.SectionLabel

/**
 * The photos an import was read from (#17 AC4, AC5), to check the form against: a row of
 * thumbnails, each opening a full-screen viewer (pinch to zoom, drag to pan) with Use as recipe photo.
 */
@Composable
internal fun ImportPhotosSection(pages: List<ByteArray>, onUseAsPhoto: (Int) -> Unit, modifier: Modifier = Modifier) {
    var viewing by rememberSaveable { mutableStateOf<Int?>(null) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.recipe_form_photos_title))
        Text(
            stringResource(R.string.recipe_form_photos_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(pages) { index, page ->
                Surface(
                    onClick = { viewing = index },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag(IMPORT_PHOTO_TAG),
                ) {
                    AsyncImage(
                        model = page,
                        contentDescription = stringResource(R.string.recipe_form_photos_page, index + 1),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 96.dp, height = 128.dp).clip(MaterialTheme.shapes.small),
                    )
                }
            }
        }
    }
    val index = viewing
    val page = index?.let { pages.getOrNull(it) }
    if (index != null && page != null) {
        PhotoViewer(
            index = index,
            page = page,
            onUseAsPhoto = {
                viewing = null
                onUseAsPhoto(index)
            },
            onClose = { viewing = null },
        )
    }
}

/** Photo [index] full screen, on black, to zoom into; Close, and Use as recipe photo. */
@Composable
private fun PhotoViewer(index: Int, page: ByteArray, onUseAsPhoto: () -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val transform = rememberTransformableState { _, zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, MAX_ZOOM)
            offset = if (scale == 1f) Offset.Zero else offset + pan
        }
        Box(Modifier.fillMaxSize().background(Color.Black).testTag(IMPORT_PHOTO_VIEWER_TAG)) {
            AsyncImage(
                model = page,
                contentDescription = stringResource(R.string.recipe_form_photos_page, index + 1),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .transformable(transform)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onClose,
                        colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
                    ) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.recipe_ai_substitute_close))
                    }
                    Text(
                        stringResource(R.string.recipe_form_photos_page, index + 1),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                }
                Box(Modifier.weight(1f))
                Button(onClick = onUseAsPhoto, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.recipe_form_photos_use))
                }
            }
        }
    }
}

private const val MAX_ZOOM = 5f

internal const val IMPORT_PHOTO_TAG = "import_photo"
internal const val IMPORT_PHOTO_VIEWER_TAG = "import_photo_viewer"

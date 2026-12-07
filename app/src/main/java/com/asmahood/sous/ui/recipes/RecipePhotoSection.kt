package com.asmahood.sous.ui.recipes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import com.asmahood.sous.R
import java.io.File

private val PhotoShape = RoundedCornerShape(12.dp)

/** The photo's width to height. */
private const val PHOTO_ASPECT = 16f / 9f

/**
 * The recipe's optional photo, at the top of the form. Without one, a box offers Add photo; with
 * one, the photo shows with Replace and Remove under it. Add photo and Replace open a menu:
 * Choose from gallery, and Take photo when the device has a camera ([canTakePhoto]).
 */
@Composable
internal fun PhotoSection(
    state: RecipeFormUiState,
    actions: RecipeFormActions,
    canTakePhoto: Boolean,
    modifier: Modifier = Modifier,
) {
    val photo = state.form.photoPath
    val boxModifier = Modifier
        .fillMaxWidth()
        .aspectRatio(PHOTO_ASPECT)
    Column(modifier) {
        when {
            state.photoImporting -> PhotoPlaceholder(boxModifier) {
                val loading = stringResource(R.string.recipe_form_photo_loading)
                CircularProgressIndicator(Modifier.semantics { contentDescription = loading })
            }
            photo == null -> PhotoSourceMenuAnchor(actions, canTakePhoto) { openMenu ->
                PhotoPlaceholder(boxModifier, onClick = openMenu) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_image),
                            contentDescription = null,
                            modifier = Modifier.size(32.dp),
                        )
                        Text(stringResource(R.string.recipe_form_add_photo), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            else -> {
                SubcomposeAsyncImage(
                    model = File(photo),
                    contentDescription = stringResource(R.string.recipe_form_photo),
                    contentScale = ContentScale.Crop,
                    modifier = boxModifier.clip(PhotoShape),
                    // The box keeps its outline while the file decodes, instead of going blank.
                    loading = { PhotoPlaceholder(Modifier.fillMaxSize()) {} },
                    error = {
                        // The file is gone (a restore brings recipes back without photos).
                        PhotoPlaceholder(Modifier.fillMaxSize()) {
                            Icon(painter = painterResource(R.drawable.ic_image), contentDescription = null)
                        }
                    },
                )
                Row {
                    PhotoSourceMenuAnchor(actions, canTakePhoto) { openMenu ->
                        TextButton(onClick = openMenu) { Text(stringResource(R.string.recipe_form_photo_replace)) }
                    }
                    TextButton(onClick = actions.onRemovePhoto) {
                        Text(stringResource(R.string.recipe_form_photo_remove))
                    }
                }
            }
        }
    }
}

/** The photo's box when there's no photo to show: outlined, with [content] in the middle. */
@Composable
private fun PhotoPlaceholder(
    modifier: Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val color = MaterialTheme.colorScheme.surfaceContainerLow
    val contentColor = MaterialTheme.colorScheme.onSurfaceVariant
    val inner: @Composable () -> Unit = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() } }
    if (onClick != null) {
        Surface(onClick = onClick, modifier, shape = PhotoShape, color = color, contentColor = contentColor, border = border, content = inner)
    } else {
        Surface(modifier, shape = PhotoShape, color = color, contentColor = contentColor, border = border, content = inner)
    }
}

/** [anchor], given a way to open the photo source menu, which drops down from it. */
@Composable
private fun PhotoSourceMenuAnchor(
    actions: RecipeFormActions,
    canTakePhoto: Boolean,
    anchor: @Composable (openMenu: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        anchor { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.recipe_form_photo_gallery)) },
                leadingIcon = { Icon(painter = painterResource(R.drawable.ic_image), contentDescription = null) },
                onClick = {
                    open = false
                    actions.onChooseFromGallery()
                },
            )
            if (canTakePhoto) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.recipe_form_photo_camera)) },
                    leadingIcon = { Icon(painter = painterResource(R.drawable.ic_photo_camera), contentDescription = null) },
                    onClick = {
                        open = false
                        actions.onTakePhoto()
                    },
                )
            }
        }
    }
}

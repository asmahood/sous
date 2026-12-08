package com.asmahood.sous.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import com.asmahood.sous.R
import java.io.File

private val ThumbnailShape = RoundedCornerShape(8.dp)

/** A recipe card's 56 dp photo, or an image placeholder when it has none or the file is gone. */
@Composable
internal fun RecipeThumbnail(photoPath: String?) {
    val modifier = Modifier.size(56.dp)
    if (photoPath == null) {
        ThumbnailPlaceholder(modifier)
    } else {
        SubcomposeAsyncImage(
            model = File(photoPath),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(ThumbnailShape),
            loading = { ThumbnailPlaceholder(Modifier.fillMaxSize()) },
            // The file is gone (a restore brings recipes back without photos).
            error = { ThumbnailPlaceholder(Modifier.fillMaxSize()) },
        )
    }
}

@Composable
private fun ThumbnailPlaceholder(modifier: Modifier) {
    Surface(
        modifier = modifier,
        shape = ThumbnailShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_image), contentDescription = null, modifier = Modifier.size(24.dp))
        }
    }
}

package com.asmahood.sous.ui.recipes

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.ui.theme.extendedColors

/** A small pill saying how [bucket] stands: Ready, Almost or Needs shopping. */
@Composable
internal fun RecipeBucketBadge(bucket: Bucket, modifier: Modifier = Modifier) {
    val extended = MaterialTheme.extendedColors
    val (container, content) = when (bucket) {
        Bucket.READY -> extended.ready.colorContainer to extended.ready.onColorContainer
        Bucket.ALMOST -> extended.warning.colorContainer to extended.warning.onColorContainer
        Bucket.NEEDS_SHOPPING -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(modifier = modifier, color = container, contentColor = content, shape = RoundedCornerShape(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painter = painterResource(if (bucket == Bucket.READY) R.drawable.ic_check else R.drawable.ic_shopping_cart),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Text(stringResource(bucket.badgeLabel), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@get:StringRes
internal val Bucket.badgeLabel: Int
    get() = when (this) {
        Bucket.READY -> R.string.recipes_badge_ready
        Bucket.ALMOST -> R.string.recipes_badge_almost
        Bucket.NEEDS_SHOPPING -> R.string.recipes_badge_needs_shopping
    }

package com.asmahood.sous.ui.recipes

import android.content.res.Configuration
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.asmahood.sous.R
import com.asmahood.sous.ui.components.PlaceholderScreen
import com.asmahood.sous.ui.theme.SousTheme

/** Recipes tab home. Placeholder apart from the top-bar action that opens the catalog. */
@Composable
fun RecipesScreen(onOpenCatalog: () -> Unit, modifier: Modifier = Modifier) {
    PlaceholderScreen(
        title = stringResource(R.string.tab_recipes),
        modifier = modifier,
        actions = {
            IconButton(onClick = onOpenCatalog) {
                Icon(
                    painter = painterResource(R.drawable.ic_nutrition),
                    contentDescription = stringResource(R.string.action_open_catalog),
                )
            }
        },
    )
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Light", uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun RecipesScreenPreview() {
    SousTheme {
        RecipesScreen(onOpenCatalog = {})
    }
}

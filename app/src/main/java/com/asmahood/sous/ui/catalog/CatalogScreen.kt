package com.asmahood.sous.ui.catalog

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.asmahood.sous.R
import com.asmahood.sous.ui.components.PlaceholderScreen
import com.asmahood.sous.ui.theme.SousTheme

/** Ingredient catalog (full-screen route). Placeholder until the catalog screen is built. */
@Composable
fun CatalogScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    PlaceholderScreen(
        title = stringResource(R.string.title_catalog),
        modifier = modifier,
        onBack = onBack,
    )
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Light", uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun CatalogScreenPreview() {
    SousTheme {
        CatalogScreen(onBack = {})
    }
}

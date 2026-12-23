package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository

/**
 * An Ask AI view model (#390) for a screen test that calls a route composable: with no
 * [providers], Ask AI is never offered. Build it once Main is set (its scope reads Main).
 */
fun askAiViewModel(vararg providers: AiProvider): AskAiSeasoningViewModel = AskAiSeasoningViewModel(
    AiSeasoningIdeas(
        AiRouter(FakeSettingsRepository(Settings()), providers.toSet()),
        FakeKitchenStateRepository(),
        FakeCatalogRepository(),
        FakeRecipeRepository(),
        FakeTagRepository(),
    ),
)

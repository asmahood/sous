package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository

/** [AiSubstitutes] through a real router over [providers] (none: AI isn't supported), with [catalog]'s aliases. */
internal fun aiSubstitutes(vararg providers: AiProvider, catalog: FakeCatalogRepository = FakeCatalogRepository()) =
    AiSubstitutes(AiRouter(FakeSettingsRepository(Settings()), providers.toSet()), catalog)

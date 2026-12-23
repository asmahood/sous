package com.asmahood.sous.ui.suggest

import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.SidesWanted
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What Suggest something new was last asked for while the app is open (#406): the [kind], [cuisine]
 * (null for any) and [sides], so reopening the sheet from Today or Recipes keeps them. Not saved:
 * a new session starts on a meal, any cuisine.
 */
@Singleton
class SuggestMemory @Inject constructor() {
    @Volatile var kind: IdeaKind? = null

    @Volatile var cuisine: String? = null

    @Volatile var sides: SidesWanted? = null
}

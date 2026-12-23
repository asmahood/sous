package com.asmahood.sous.engine.model

/**
 * Whether a recipe is in the user's library (#387). Only seasonings an AI invents for one meal
 * start as a [TRIAL]; every other recipe is [LIBRARY].
 */
enum class LibraryStatus {
    /** In the library: listed, offered and searchable. Every recipe the user adds, and a kept trial. */
    LIBRARY,

    /** An AI seasoning tried on a meal and not yet kept: it plans and cooks, but isn't listed or offered. */
    TRIAL,

    /** A trial the user didn't keep: hidden everywhere, kept only so its meals keep their history. */
    DISCARDED,
}

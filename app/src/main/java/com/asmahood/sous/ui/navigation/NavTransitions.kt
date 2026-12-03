package com.asmahood.sous.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.navigation.NavBackStackEntry

/*
 * NavHost transitions. Going deeper slides the new screen in from the end edge over the current
 * one, which drifts a quarter width toward the start; going back reverses it. A back swipe
 * drives the same slide with the finger, so the screen being left follows it off the edge.
 * Every screen draws an opaque Scaffold, so the screen underneath never shows through.
 *
 * Switching between tab homes is not a move deeper or back, so it crossfades instead.
 */

private const val SLIDE_MILLIS = 300
private const val FADE_MILLIS = 150

/** How far the screen underneath moves, as a fraction of the width. */
private const val UNDERLAY_SHIFT = 4

private typealias NavTransitionScope = AnimatedContentTransitionScope<NavBackStackEntry>

private fun <T> slideSpec() = tween<T>(SLIDE_MILLIS, easing = FastOutSlowInEasing)

private fun NavTransitionScope.isTabSwitch(): Boolean =
    initialState.destination.isTabHome() && targetState.destination.isTabHome()

internal val sousEnterTransition: NavTransitionScope.() -> EnterTransition = {
    if (isTabSwitch()) {
        fadeIn(tween(FADE_MILLIS))
    } else {
        slideIntoContainer(SlideDirection.Start, slideSpec())
    }
}

internal val sousExitTransition: NavTransitionScope.() -> ExitTransition = {
    if (isTabSwitch()) {
        fadeOut(tween(FADE_MILLIS))
    } else {
        slideOutOfContainer(SlideDirection.Start, slideSpec(), targetOffset = { it / UNDERLAY_SHIFT })
    }
}

internal val sousPopEnterTransition: NavTransitionScope.() -> EnterTransition = {
    if (isTabSwitch()) {
        fadeIn(tween(FADE_MILLIS))
    } else {
        slideIntoContainer(SlideDirection.End, slideSpec(), initialOffset = { it / UNDERLAY_SHIFT })
    }
}

internal val sousPopExitTransition: NavTransitionScope.() -> ExitTransition = {
    if (isTabSwitch()) {
        fadeOut(tween(FADE_MILLIS))
    } else {
        slideOutOfContainer(SlideDirection.End, slideSpec())
    }
}

/** A back swipe from either edge plays the pop slide, scrubbed by the gesture. */
internal val sousPredictivePopEnterTransition: NavTransitionScope.(Int) -> EnterTransition = {
    sousPopEnterTransition()
}

internal val sousPredictivePopExitTransition: NavTransitionScope.(Int) -> ExitTransition = {
    sousPopExitTransition()
}

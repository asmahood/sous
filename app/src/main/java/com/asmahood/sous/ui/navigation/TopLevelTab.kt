package com.asmahood.sous.ui.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.asmahood.sous.R

/** The five bottom-nav tabs, in display order. */
enum class TopLevelTab(
    /** Nested graph the bottom bar navigates to. */
    val graph: Any,
    /** The graph's start destination; the bottom bar shows only on these. */
    val home: Any,
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
) {
    TODAY(TodayGraph, TodayHome, R.string.tab_today, R.drawable.ic_today),
    PLAN(PlanGraph, PlanHome, R.string.tab_plan, R.drawable.ic_calendar_month),
    RECIPES(RecipesGraph, RecipesHome, R.string.tab_recipes, R.drawable.ic_menu_book),
    KITCHEN(KitchenGraph, KitchenHome, R.string.tab_kitchen, R.drawable.ic_kitchen),
    GROCERY(GroceryGraph, GroceryHome, R.string.tab_grocery, R.drawable.ic_shopping_cart),
}

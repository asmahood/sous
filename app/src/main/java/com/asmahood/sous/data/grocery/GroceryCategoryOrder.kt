package com.asmahood.sous.data.grocery

import com.asmahood.sous.engine.model.Category

/** The grocery list's store order of categories (#27 AC2). */
internal object GroceryCategoryOrder {

    /**
     * [catalog] (any order) in the user's [savedIds] order: saved ids that
     * still exist first, then every category they don't name in catalog order
     * (sort order, then id), so a new category lands at the end. Unknown and
     * repeated ids are ignored; no saved ids is the catalog's order.
     */
    fun apply(catalog: List<Category>, savedIds: List<Long>): List<Category> {
        val inCatalogOrder = catalog.distinctBy { it.id }.sortedWith(compareBy({ it.sortOrder }, { it.id }))
        val byId = inCatalogOrder.associateBy { it.id }
        val saved = savedIds.distinct().mapNotNull { byId[it] }
        val savedSet = saved.map { it.id }.toSet()
        return saved + inCatalogOrder.filter { it.id !in savedSet }
    }
}

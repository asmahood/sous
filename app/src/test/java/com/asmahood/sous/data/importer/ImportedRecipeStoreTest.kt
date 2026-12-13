package com.asmahood.sous.data.importer

import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class ImportedRecipeStoreTest {

    private val store = ImportedRecipeStore()
    private val recipe = ImportedRecipe(
        name = "Soup",
        servings = 4,
        prepMinutes = null,
        cookMinutes = null,
        totalMinutes = null,
        ingredientLines = listOf("1 onion"),
        steps = listOf("Cook it."),
        imageUrl = null,
        sourceUrl = "https://example.com/soup",
    )

    @Test
    fun `take returns what put held, under its token`() {
        val token = store.put(recipe, "photo.jpg")

        assertEquals(ImportedRecipeEntry(recipe, "photo.jpg"), store.take(token))
    }

    @Test
    fun `take removes the entry`() {
        val token = store.put(recipe, null)
        store.take(token)

        assertNull(store.take(token))
    }

    @Test
    fun `an unknown token takes nothing`() {
        store.put(recipe, null)

        assertNull(store.take("not-a-token"))
    }

    @Test
    fun `each put gets its own token`() {
        assertNotEquals(store.put(recipe, null), store.put(recipe, null))
    }
}

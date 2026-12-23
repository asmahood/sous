package com.asmahood.sous.ui.importer

import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.DraftField
import com.asmahood.sous.data.importer.UnsureField
import com.asmahood.sous.engine.importer.ImportedComponent
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A recipe AI read from photos (#17) as the recipe form gets it, with what AI was unsure of (AC3). */
@RunWith(SousJUnitRunner::class)
class PhotoDraftMappingTest {

    private val pages = listOf(byteArrayOf(1), byteArrayOf(2))

    private val draft = AiRecipeDraft(
        name = " Grandma's stew ",
        type = RecipeType.MAIN,
        minutes = 90,
        portions = 6,
        ingredientLines = listOf("500 g beef", " ", "2 onions", "1 tsp salt"),
        steps = listOf(" Brown the beef. ", "", "Simmer."),
        cuisine = "irish",
        confidence = mapOf(DraftField.NAME to 0.95, DraftField.PORTIONS to 0.4, DraftField.MINUTES to 0.7, DraftField.STEPS to 0.69),
        lineConfidence = listOf(0.9, null, 0.3, null),
    )

    @Test
    fun `the recipe is filled from the draft, saved as AI, with its pages`() {
        val entry = PhotoDraftMapping.toEntry(draft, pages, cuisines = listOf("Irish", "Italian"))

        val recipe = entry.recipe
        assertEquals("Grandma's stew", recipe.name)
        assertEquals(6, recipe.servings)
        assertEquals(90, recipe.totalMinutes)
        assertNull(recipe.prepMinutes)
        assertNull(recipe.cookMinutes)
        assertEquals(listOf("500 g beef", "2 onions", "1 tsp salt"), recipe.ingredientLines)
        assertEquals(listOf("Brown the beef.", "Simmer."), recipe.steps)
        assertEquals("", recipe.sourceUrl)
        assertEquals(RecipeSource.AI, entry.source)
        assertEquals(RecipeType.MAIN, entry.type)
        assertEquals("Irish", entry.cuisine)
        assertEquals(pages, entry.pages)
        assertNull(entry.photoPath)
    }

    @Test
    fun `prep and cook times read apart go to the form apart`() {
        val entry = PhotoDraftMapping.toEntry(draft.copy(minutes = null, prepMinutes = 20, cookMinutes = 50), pages, emptyList())

        assertEquals(20, entry.recipe.prepMinutes)
        assertEquals(50, entry.recipe.cookMinutes)
        assertNull(entry.recipe.totalMinutes)
    }

    @Test
    fun `times AI guessed at are unsure`() {
        val guessed = draft.copy(confidence = mapOf(DraftField.MINUTES to 0.3, DraftField.STEPS to 0.2))
        val entry = PhotoDraftMapping.toEntry(guessed, pages, emptyList())

        assertEquals(setOf(UnsureField.TIMES, UnsureField.STEPS), entry.unsure)
    }

    @Test
    fun `fields rated below the threshold are unsure, at it or unrated they're not`() {
        val entry = PhotoDraftMapping.toEntry(draft, pages, cuisines = emptyList())

        // Name 0.95 sure, minutes exactly 0.7 sure; portions 0.4 and steps 0.69 unsure.
        assertEquals(setOf(UnsureField.SERVINGS, UnsureField.STEPS), entry.unsure)
        assertNull(entry.cuisine)
    }

    @Test
    fun `lines are unsure by their own rating, indexed as kept`() {
        val entry = PhotoDraftMapping.toEntry(draft, pages, cuisines = emptyList())

        // Kept lines: beef (0.9), onions (0.3), salt (unrated, and no rating for the whole list).
        assertEquals(setOf(1), entry.unsureLines)
    }

    @Test
    fun `an unrated line goes by the ingredients' rating as a whole`() {
        val rated = draft.copy(confidence = mapOf(DraftField.INGREDIENTS to 0.5))

        val entry = PhotoDraftMapping.toEntry(rated, pages, cuisines = emptyList())

        assertEquals(setOf(1, 2), entry.unsureLines)
        assertTrue(entry.unsure.isEmpty())
    }

    @Test
    fun `a rub keeps what it suits, and nonsense numbers are dropped`() {
        val rub = draft.copy(type = RecipeType.SPICE_RUB, suits = setOf(Protein.PORK), minutes = 0, portions = -1)

        val entry = PhotoDraftMapping.toEntry(rub, pages, cuisines = emptyList())

        assertEquals(RecipeType.SPICE_RUB, entry.type)
        assertEquals(setOf(Protein.PORK), entry.suits)
        assertNull(entry.recipe.totalMinutes)
        assertNull(entry.recipe.servings)
    }

    @Test
    fun `entering it by hand is an empty recipe with the pages, saved as typed in`() {
        val entry = PhotoDraftMapping.manualEntry(pages)

        assertEquals("", entry.recipe.name)
        assertTrue(entry.recipe.ingredientLines.isEmpty())
        assertNull(entry.source)
        assertEquals(pages, entry.pages)
    }

    @Test
    fun `the page's own seasoning goes to the form (#391)`() {
        val own = ImportedComponent(RecipeType.SAUCE, "Gravy", listOf("2 tbsp flour"))
        assertEquals(own, PhotoDraftMapping.toEntry(draft.copy(component = own), pages, emptyList()).recipe.component)
        assertNull(PhotoDraftMapping.toEntry(draft, pages, emptyList()).recipe.component)
    }
}

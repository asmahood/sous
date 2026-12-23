package com.asmahood.sous.ai.gemini

import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class GeminiSchemasTest {

    @Test
    fun `every shape has a schema that builds`() {
        GeminiShape.entries.forEach { GeminiSchemas.of(it) }
    }

    @Test
    fun `meal ideas ask for a list of meals, each a main with sides (#398)`() {
        val meals = GeminiSchemas.of(GeminiShape.MEALS)
        assertEquals(listOf("meals"), meals.properties!!.keys.toList())
        val meal = meals.properties!!.getValue("meals").items!!
        assertEquals(setOf("why", "main", "sides"), meal.properties!!.keys)
        assertEquals(listOf("main", "sides"), meal.required)
        val main = meal.properties!!.getValue("main")
        assertEquals(listOf("name", "ingredients"), main.required)
        assertEquals(true, "marinate_hours" in main.properties!!)
        val side = meal.properties!!.getValue("sides").items!!
        assertEquals(setOf("existing", "recipe", "reason"), side.properties!!.keys)
        assertEquals(false, "marinate_hours" in side.properties!!.getValue("recipe").properties!!)
    }
}

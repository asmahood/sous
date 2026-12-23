package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class ChatGptModelsTest {

    /** A plan's list in the shape `/v1/models` gives it, in its own order (not by priority). */
    private val plan = """
        {"models":[
          {"slug":"gpt-new","display_name":"GPT New","priority":2,"visibility":"list",
           "supported_reasoning_levels":[{"effort":"low","description":"Fast"},{"effort":"medium"},{"effort":"high"}],
           "input_modalities":["text","image"]},
          {"slug":"gpt-top","display_name":"GPT Top","priority":1,"visibility":"list","model_specialty":null,
           "supported_reasoning_levels":[{"effort":"medium"},{"effort":"high"},{"effort":"xhigh"}],
           "input_modalities":["text"]},
          {"slug":"gpt-code","display_name":"GPT Code","priority":0,"visibility":"list","model_specialty":"coding",
           "supported_reasoning_levels":[{"effort":"minimal"},{"effort":"low"}],
           "input_modalities":["text","image"]},
          {"slug":"gpt-mini","display_name":"GPT Mini","priority":5,"visibility":"list","model_specialty":"general",
           "supported_reasoning_levels":[{"effort":"minimal"},{"effort":"low"}],
           "input_modalities":["text","image"]},
          {"slug":"gpt-hidden","priority":-1,"visibility":"hide"}
        ]}
    """.trimIndent()

    private val models = ChatGptModels.parse(plan)

    @Test
    fun `parses listed models with their fields, dropping hidden ones`() {
        assertEquals(listOf("gpt-new", "gpt-top", "gpt-code", "gpt-mini"), models.map { it.slug })
        val new = models.first()
        assertEquals("GPT New", new.label)
        assertEquals(2, new.priority)
        assertEquals(listOf("low", "medium", "high"), new.reasoningLevels)
        assertEquals(true, new.takesImages)
        assertEquals("coding", models[2].specialty)
        assertTrue(models[3].isGeneral)
    }

    @Test
    fun `recipe ideas use the top-ranked general model at its default`() {
        assertEquals(ModelChoice("gpt-top", null), ChatGptModels.automatic(models, AiTask.RECIPES))
        assertEquals(ModelChoice("gpt-top", null), ChatGptModels.automatic(models, AiTask.COOK_PLAN))
    }

    @Test
    fun `photo import uses the top-ranked general model that reads images`() {
        assertEquals(ModelChoice("gpt-new", null), ChatGptModels.automatic(models, AiTask.PHOTO_EXTRACT))
    }

    @Test
    fun `short tasks use the top-ranked general model with the least reasoning, asking for it`() {
        val choice = ModelChoice("gpt-mini", "minimal")
        assertEquals(choice, ChatGptModels.automatic(models, AiTask.SUBSTITUTES))
        assertEquals(choice, ChatGptModels.automatic(models, AiTask.RUBS))
    }

    @Test
    fun `chat is quick, at the least reasoning, also for a chosen model`() {
        assertEquals(ModelChoice("gpt-mini", "minimal"), ChatGptModels.automatic(models, AiTask.CHAT))
        assertEquals(ModelChoice("gpt-new", "low"), ChatGptModels.choose(models, AiTask.CHAT, "gpt-new"))
    }

    @Test
    fun `the same list always gives the same choice`() {
        val again = ChatGptModels.parse(plan)
        AiTask.entries.forEach { task -> assertEquals(ChatGptModels.automatic(models, task), ChatGptModels.automatic(again, task)) }
    }

    @Test
    fun `missing fields fall back to the list's order and the model's default`() {
        val bare = ChatGptModels.parse("""{"models":[{"slug":"gpt-a"},{"slug":"gpt-b"}]}""")
        AiTask.entries.forEach { task -> assertEquals(ModelChoice("gpt-a", null), ChatGptModels.automatic(bare, task)) }
        assertEquals(ChatGptModel("gpt-a"), bare.first())
        assertEquals("gpt-a", bare.first().label)
        assertNull(bare.first().takesImages)
    }

    @Test
    fun `models with a priority rank before those without, and ties keep the list's order`() {
        val list = ChatGptModels.parse(
            """{"models":[{"slug":"no-priority"},{"slug":"tie-1","priority":3},{"slug":"tie-2","priority":3}]}""",
        )
        assertEquals("tie-1", ChatGptModels.automatic(list, AiTask.RECIPES)?.slug)
    }

    @Test
    fun `specialists are used only when there's no general model`() {
        val list = ChatGptModels.parse(
            """{"models":[{"slug":"code-b","priority":2,"model_specialty":"coding"},{"slug":"code-a","priority":1,"model_specialty":"coding"}]}""",
        )
        assertEquals("code-a", ChatGptModels.automatic(list, AiTask.RECIPES)?.slug)
    }

    @Test
    fun `photo import has no model when the list says none reads images`() {
        val list = ChatGptModels.parse("""{"models":[{"slug":"gpt-text","input_modalities":["text"]}]}""")
        assertNull(ChatGptModels.automatic(list, AiTask.PHOTO_EXTRACT))
        assertEquals("gpt-text", ChatGptModels.automatic(list, AiTask.RECIPES)?.slug)
    }

    @Test
    fun `reasoning levels may be plain strings, and unknown efforts are never asked for`() {
        val list = ChatGptModels.parse(
            """{"models":[{"slug":"gpt-a","supported_reasoning_levels":["turbo","high","low"]}]}""",
        )
        assertEquals(listOf("turbo", "high", "low"), list.single().reasoningLevels)
        assertEquals(ModelChoice("gpt-a", "low"), ChatGptModels.automatic(list, AiTask.SUBSTITUTES))
    }

    @Test
    fun `fields of an unexpected shape read as missing`() {
        val list = ChatGptModels.parse(
            """{"data":[{"id":"gpt-a","priority":"first","model_specialty":7,"supported_reasoning_levels":"low","input_modalities":"text"},{"display_name":"no slug"}]}""",
        )
        assertEquals(listOf(ChatGptModel("gpt-a")), list)
    }

    @Test
    fun `a chosen model the list has is used, with its lowest effort for short tasks`() {
        assertEquals(ModelChoice("gpt-new", "low"), ChatGptModels.choose(models, AiTask.SUBSTITUTES, "gpt-new"))
        assertEquals(ModelChoice("gpt-new", null), ChatGptModels.choose(models, AiTask.RECIPES, "gpt-new"))
        assertEquals(ModelChoice("gpt-code", null), ChatGptModels.choose(models, AiTask.PHOTO_EXTRACT, "gpt-code"))
    }

    @Test
    fun `a chosen model the list no longer has falls back to Automatic`() {
        AiTask.entries.forEach { task ->
            assertEquals(ChatGptModels.automatic(models, task), ChatGptModels.choose(models, task, "gpt-gone"))
        }
    }

    @Test
    fun `a chosen model that can't read images isn't used for photo import`() {
        assertEquals(ModelChoice("gpt-new", null), ChatGptModels.choose(models, AiTask.PHOTO_EXTRACT, "gpt-top"))
    }

    @Test
    fun `the debug description is model metadata only`() {
        assertEquals(
            "gpt-mini priority=5 specialty=general levels=[minimal, low] modalities=[text, image]",
            models.last().describe(),
        )
    }
}

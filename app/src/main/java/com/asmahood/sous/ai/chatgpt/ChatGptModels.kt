package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.AiTask
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * A model the user's ChatGPT plan offers, as `GET /v1/models` lists it. Every field but [slug] may be
 * missing from the list, and is then null.
 */
data class ChatGptModel(
    val slug: String,
    val displayName: String? = null,
    /** Lower is preferred. */
    val priority: Int? = null,
    /** What the model is for, such as a coding model; null or "general" for a general-purpose one. */
    val specialty: String? = null,
    /** The reasoning efforts it accepts, such as "low" or "high". */
    val reasoningLevels: List<String>? = null,
    /** What it reads, such as "text" and "image". */
    val inputModalities: List<String>? = null,
) {
    /** The name to show: the display name, or the slug when there's none. */
    val label: String get() = displayName?.takeIf { it.isNotBlank() } ?: slug

    /** Whether it reads images, or null when the list doesn't say. */
    val takesImages: Boolean? get() = inputModalities?.contains("image")

    val isGeneral: Boolean get() = specialty.isNullOrBlank() || specialty.equals("general", ignoreCase = true)

    /** Model metadata only, for a debug log line. */
    fun describe(): String =
        "$slug priority=$priority specialty=$specialty levels=$reasoningLevels modalities=$inputModalities"
}

/** The model a request uses, and the reasoning effort to ask for (null sends none: the model's default). */
data class ModelChoice(val slug: String, val effort: String?)

/** Reading the model list and choosing a model for each task. */
object ChatGptModels {

    /** Reasoning efforts from least to most; efforts not named here are never asked for. */
    val EFFORTS = listOf("none", "minimal", "low", "medium", "high", "xhigh")

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The listed models from a `GET /v1/models` body (`models` or `data`), in its order. Hidden models
     * (`visibility` other than "list") and entries without a slug are dropped; a field of an unexpected
     * shape reads as missing.
     */
    fun parse(body: String): List<ChatGptModel> {
        val root = json.parseToJsonElement(body).jsonObject
        val list = (root["models"] ?: root["data"]) as? JsonArray ?: return emptyList()
        return list.mapNotNull { it as? JsonObject }
            .filter { it.string("visibility").let { v -> v == null || v == "list" } }
            .mapNotNull { o ->
                val slug = (o.string("slug") ?: o.string("id"))?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                ChatGptModel(
                    slug = slug,
                    displayName = o.string("display_name"),
                    priority = (o["priority"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull,
                    specialty = o.string("model_specialty"),
                    reasoningLevels = (o["supported_reasoning_levels"] as? JsonArray)?.mapNotNull { level ->
                        when (level) {
                            is JsonPrimitive -> level.contentOrNull
                            is JsonObject -> level.string("effort")
                            else -> null
                        }
                    },
                    inputModalities = (o["input_modalities"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                )
            }
    }

    /**
     * The model for [task]: [chosen] when the list still offers it (and, for photo import, it doesn't
     * say it can't read images), otherwise [automatic]. Substitutes, rubs and chat ask for the chosen
     * model's lowest effort; the other tasks use its default.
     */
    fun choose(models: List<ChatGptModel>, task: AiTask, chosen: String?): ModelChoice? {
        val model = chosen?.let { slug -> models.firstOrNull { it.slug == slug } }
        if (model != null && !(task == AiTask.PHOTO_EXTRACT && model.takesImages == false)) {
            return ModelChoice(model.slug, if (task.isShort) lowestEffort(model) else null)
        }
        return automatic(models, task)
    }

    /**
     * Automatic: the same list always gives the same choice.
     *
     * 1. Only general-purpose models are considered (no `model_specialty`, or "general"); specialists,
     *    such as a coding model, only when the list has no general one.
     * 2. They are ranked by `priority`, lowest first; models without one come after, and ties keep the
     *    list's order.
     * 3. Recipe ideas, seasoning options for a dish (#390; a capable model, which has to weigh the
     *    dish's cut, cuisine and method) and a cooking plan (#396, which has to fit several dishes'
     *    steps together): the top-ranked one, at its default reasoning effort.
     * 4. Photo import: the top-ranked one that reads images; when no model says what it reads, the
     *    top-ranked one; when they say and none reads images, none (the task fails).
     * 5. Substitutes, rubs and chat (a fast model, for a quick reply): the list doesn't say how fast a model is, so fast means
     *    the least reasoning. Take the lowest effort any of them accepts ([EFFORTS] order), and the
     *    top-ranked model that accepts it, asking for that effort. When no model lists its efforts,
     *    the top-ranked one at its default.
     */
    fun automatic(models: List<ChatGptModel>, task: AiTask): ModelChoice? {
        val ranked = (models.filter { it.isGeneral }.ifEmpty { models })
            .withIndex()
            .sortedWith(compareBy<IndexedValue<ChatGptModel>>({ it.value.priority == null }, { it.value.priority }, { it.index }))
            .map { it.value }
        return when (task) {
            AiTask.RECIPES, AiTask.SEASONING_IDEAS, AiTask.COOK_PLAN -> ranked.firstOrNull()?.let { ModelChoice(it.slug, null) }
            AiTask.PHOTO_EXTRACT -> {
                val model = if (ranked.any { it.takesImages != null }) ranked.firstOrNull { it.takesImages == true } else ranked.firstOrNull()
                model?.let { ModelChoice(it.slug, null) }
            }
            AiTask.SUBSTITUTES, AiTask.RUBS, AiTask.CHAT -> {
                val floor = ranked.mapNotNull { lowestEffort(it) }.minByOrNull { EFFORTS.indexOf(it) }
                val model = floor?.let { effort -> ranked.first { it.reasoningLevels.orEmpty().contains(effort) } } ?: ranked.firstOrNull()
                model?.let { ModelChoice(it.slug, floor) }
            }
        }
    }

    /** The least reasoning effort [model] accepts, or null when it doesn't list any known effort. */
    fun lowestEffort(model: ChatGptModel): String? =
        model.reasoningLevels.orEmpty().filter { it in EFFORTS }.minByOrNull { EFFORTS.indexOf(it) }

    private val AiTask.isShort: Boolean get() = this == AiTask.SUBSTITUTES || this == AiTask.RUBS || this == AiTask.CHAT

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}

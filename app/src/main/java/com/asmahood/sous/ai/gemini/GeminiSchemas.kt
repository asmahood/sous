package com.asmahood.sous.ai.gemini

import com.google.firebase.ai.type.Schema

/**
 * The response schemas Gemini answers in: the JSON shapes in AiDrafts.kt, which the tolerant
 * AiDraftParser reads. Only the fields a draft can't do without are required.
 */
internal object GeminiSchemas {

    fun of(shape: GeminiShape): Schema = when (shape) {
        GeminiShape.RECIPES -> recipes
        GeminiShape.MEALS -> meals
        GeminiShape.SUBSTITUTES -> substitutes
        GeminiShape.CHAT -> chat
        GeminiShape.SEASONING_OPTIONS -> seasoningOptions
        GeminiShape.COOK_PLAN -> cookPlan
    }

    private val score = Schema.double(description = "How clearly this was read, 0 to 1", minimum = 0.0, maximum = 1.0)

    /** A recipe's own rub, marinade, sauce, glaze or dressing, listed apart (#391). */
    private val component = Schema.obj(
        properties = mapOf(
            "kind" to Schema.enumeration(listOf("rub", "marinade", "sauce", "glaze", "dressing")),
            "name" to Schema.string(),
            "ingredients" to Schema.array(Schema.string(description = "One amount and one ingredient")),
            "steps" to Schema.array(Schema.string()),
            "marinate_hours" to Schema.double(description = "For a marinade: hours to marinate the dish"),
        ),
        optionalProperties = listOf("name", "steps", "marinate_hours"),
    )

    private val recipe = Schema.obj(
        properties = mapOf(
            "name" to Schema.string(),
            "description" to Schema.string(description = "One sentence"),
            "type" to Schema.enumeration(listOf("main", "side", "snack", "dessert", "rub", "marinade", "seasoning", "glaze", "dressing", "sauce")),
            "prep_minutes" to Schema.integer(description = "Prep time in minutes"),
            "cook_minutes" to Schema.integer(description = "Cook time in minutes"),
            "minutes" to Schema.integer(description = "Total time in minutes, only when prep and cook aren't given apart"),
            "portions" to Schema.integer(),
            "ingredients" to Schema.array(Schema.string(description = "One amount and one ingredient, e.g. 200 g rice")),
            "steps" to Schema.array(Schema.string()),
            "suits" to Schema.array(Schema.string(description = "A protein this rub, marinade, seasoning, glaze, dressing or sauce suits")),
            "cuisine" to Schema.string(),
            "component" to component,
            "why" to Schema.string(description = "For an idea: one short sentence on why it fits the request"),
            "confidence" to Schema.obj(
                properties = mapOf(
                    "name" to score,
                    "description" to score,
                    "times" to score,
                    "minutes" to score,
                    "portions" to score,
                    "steps" to score,
                    "cuisine" to score,
                    "ingredients" to Schema.array(score, description = "One per ingredient line, in order"),
                ),
                optionalProperties = listOf("name", "description", "times", "minutes", "portions", "steps", "cuisine", "ingredients"),
            ),
        ),
        optionalProperties = listOf(
            "description", "type", "prep_minutes", "cook_minutes", "minutes", "portions", "steps", "suits", "cuisine", "component", "why", "confidence",
        ),
    )

    private val recipes = Schema.obj(mapOf("recipes" to Schema.array(recipe)))

    /** A dish's seasoning in a meal idea (#398): one of the user's by reference, or a new recipe. */
    private val dishSeasoning = Schema.obj(
        properties = mapOf(
            "kind" to Schema.enumeration(listOf("rub", "marinade", "seasoning", "glaze", "dressing", "sauce")),
            "library" to Schema.string(description = "For one of the user's own: its reference from the list, e.g. L1"),
            "recipe" to recipe,
        ),
        optionalProperties = listOf("library", "recipe"),
    )

    /** A dish written for a meal idea (#398): a recipe, with its seasoning if any. */
    private fun mealDish(hours: Boolean): Schema {
        val extra = buildMap {
            put("seasoning", dishSeasoning)
            if (hours) put("marinate_hours", Schema.double(description = "For a marinated main: hours to marinate it"))
        }
        return Schema.obj(
            properties = mapOf(
                "name" to Schema.string(),
                "description" to Schema.string(description = "One sentence"),
                "type" to Schema.enumeration(listOf("main", "side")),
                "prep_minutes" to Schema.integer(description = "Prep time in minutes"),
                "cook_minutes" to Schema.integer(description = "Cook time in minutes"),
                "portions" to Schema.integer(),
                "ingredients" to Schema.array(Schema.string(description = "One amount and one ingredient, e.g. 200 g rice")),
                "steps" to Schema.array(Schema.string()),
                "cuisine" to Schema.string(),
            ) + extra,
            optionalProperties = listOf("description", "type", "prep_minutes", "cook_minutes", "portions", "steps", "cuisine") + extra.keys,
        )
    }

    private val meals = Schema.obj(
        mapOf(
            "meals" to Schema.array(
                Schema.obj(
                    properties = mapOf(
                        "why" to Schema.string(description = "One short sentence on why it fits the request"),
                        "main" to mealDish(hours = true),
                        "sides" to Schema.array(
                            Schema.obj(
                                properties = mapOf(
                                    "existing" to Schema.string(description = "For one of the user's sides: its reference from the list, e.g. S1"),
                                    "recipe" to mealDish(hours = false),
                                    "reason" to Schema.string(description = "One short sentence on why it goes with the main"),
                                ),
                                optionalProperties = listOf("existing", "recipe"),
                            ),
                        ),
                    ),
                    optionalProperties = listOf("why"),
                ),
                description = "Exactly 3 meal ideas",
            ),
        ),
    )

    private val seasoningOption = Schema.obj(
        properties = mapOf(
            "library" to Schema.string(description = "For one of the user's own: its reference from the list, e.g. L1"),
            "recipe" to recipe,
            "reason" to Schema.string(description = "One short sentence on why it suits this dish"),
            "marinate_hours" to Schema.double(description = "For a new marinade: hours to marinate this dish"),
        ),
        optionalProperties = listOf("library", "recipe", "marinate_hours"),
    )

    private val seasoningOptions = Schema.obj(
        mapOf("options" to Schema.array(seasoningOption, description = "At most 3; may be empty")),
    )

    private val substitute = Schema.obj(
        properties = mapOf(
            "for" to Schema.string(description = "How much of the missing ingredient these parts replace, e.g. 1 cup"),
            "parts" to Schema.array(
                Schema.obj(
                    mapOf(
                        "ingredient" to Schema.string(description = "An in-stock ingredient, named as listed"),
                        "amount" to Schema.string(description = "Amount with unit, e.g. 1 tbsp"),
                    ),
                ),
            ),
            "note" to Schema.string(description = "How it changes the dish"),
        ),
        optionalProperties = listOf("for", "note"),
    )

    private val substitutes = Schema.obj(mapOf("substitutes" to Schema.array(substitute)))

    private val card = Schema.obj(
        properties = mapOf(
            "kind" to Schema.enumeration(
                listOf("my_recipe", "new_recipe", "seasoning", "compose"),
                description = "seasoning: a rub, marinade, seasoning, glaze, dressing or sauce; always one for a question about seasoning or spicing",
            ),
            "name" to Schema.string(description = "For my_recipe: one of the user's recipes, named exactly as listed"),
            "recipe" to recipe,
            "cuisine" to Schema.string(description = "For compose: one of the listed cuisines"),
        ),
        optionalProperties = listOf("name", "recipe", "cuisine"),
    )

    private val chat = Schema.obj(
        properties = mapOf(
            "text" to Schema.string(),
            "cards" to Schema.array(card, description = "At most 3; may be empty"),
        ),
        optionalProperties = listOf("cards"),
    )

    /** A cooking plan (#396): timed lines, earliest first. */
    private val cookPlan = Schema.obj(
        mapOf(
            "lines" to Schema.array(
                Schema.obj(
                    properties = mapOf(
                        "minutes_before" to Schema.integer(description = "Whole minutes before we eat; 0 is when we eat"),
                        "dish" to Schema.string(description = "The reference of the dish the line is mainly about, e.g. D1"),
                        "text" to Schema.string(description = "One short instruction"),
                    ),
                    optionalProperties = listOf("dish"),
                ),
                description = "5 to 12 lines, earliest first",
            ),
        ),
    )
}

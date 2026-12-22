package com.asmahood.sous.engine.model

/*
 * Ingredient catalog: seeded from the bundled seed database and extendable by
 * the user. Ids are 0 until the row is saved. Shelf lives are whole days; a
 * null shelf life means "not normally stored there".
 */

/** A grocery store section. Seeded, fixed set; the user can reorder it. */
data class Category(
    val id: Long = 0,
    val name: String,
    /** Position in store-section order, ascending. */
    val sortOrder: Int,
    val defaultTrackingMode: TrackingMode,
    val defaultBaseUnit: BaseUnit,
    val defaultLocation: Location,
    val defaultPantryDays: Int? = null,
    val defaultFridgeDays: Int? = null,
    val defaultFreezerDays: Int? = null,
)

/** A catalog ingredient, seeded or custom. */
data class Ingredient(
    val id: Long = 0,
    val name: String,
    val categoryId: Long,
    val trackingMode: TrackingMode,
    val baseUnit: BaseUnit,
    /** Name of one [BaseUnit.EACH] unit ("egg", "bulb"); null for other base units. */
    val eachUnitName: String? = null,
    /** Default location when adding stock. */
    val usualLocation: Location,
    val pantryDays: Int? = null,
    val fridgeDays: Int? = null,
    val freezerDays: Int? = null,
    /** Shelf life once opened (canned tomatoes, stock); null if opening doesn't matter. */
    val openedDays: Int? = null,
    /** Where it moves once opened, usually [Location.FRIDGE]. */
    val openedLocation: Location? = null,
    /** True for salt, sugar and the like: no use-by date, never "use soon". */
    val neverExpires: Boolean = false,
    val shelfLifeSource: ShelfLifeSource,
    /** The protein this ingredient provides; null if it isn't one. */
    val protein: Protein? = null,
    /** Minimum to keep in stock, in base units; null when not kept stocked. Exact tracking only. */
    val keepStockedMin: Double? = null,
    /** Stable key of the seeded row; null for custom ingredients. */
    val seedKey: String? = null,
    /** True once the user has edited a seeded ingredient; seed updates then leave it alone. */
    val userModified: Boolean = false,
) {
    val isSeeded: Boolean get() = seedKey != null

    /** True when the ingredient isn't tracked and recipes treat it as always available (water). */
    val alwaysOnHand: Boolean get() = trackingMode == TrackingMode.ALWAYS_ON_HAND

    /** True for a seeded ingredient the user has edited: only those offer "Reset to default". */
    val canResetToDefault: Boolean get() = isSeeded && userModified

    /** Shelf life in days at [location], or null if it isn't normally stored there. */
    fun shelfLifeDays(location: Location): Int? = when (location) {
        Location.PANTRY -> pantryDays
        Location.FRIDGE -> fridgeDays
        Location.FREEZER -> freezerDays
    }
}

/** Another name an ingredient is found by ("scallion" → Green onion). Normalised lowercase singular. */
data class IngredientAlias(
    val id: Long = 0,
    val ingredientId: Long,
    val alias: String,
    val isSeeded: Boolean = false,
)

/**
 * An ingredient-specific unit: a named unit ("clove", "breast") or a volume
 * unit with a density ("cup" of flour). One [unit] is worth [factor] of the
 * ingredient's base unit.
 */
data class IngredientUnit(
    val id: Long = 0,
    val ingredientId: Long,
    val unit: String,
    val factor: Double,
    val isSeeded: Boolean = false,
) {
    init {
        require(factor > 0) { "factor must be positive, was $factor" }
    }
}

/**
 * Nutrition per 100 g, from a linked Canadian Nutrient File food or entered by
 * the user (shown from 1.2). A null value means the nutrient isn't reported.
 */
data class IngredientNutrition(
    val ingredientId: Long,
    val cnfFoodCode: Int? = null,
    val cnfFoodName: String? = null,
    /** Typical serving size in grams. */
    val servingGrams: Double? = null,
    val caloriesKcal: Double? = null,
    val fatG: Double? = null,
    /** Saturated plus trans fat. */
    val satTransFatG: Double? = null,
    val cholesterolMg: Double? = null,
    val sodiumMg: Double? = null,
    val carbohydrateG: Double? = null,
    val fibreG: Double? = null,
    val sugarsG: Double? = null,
    val proteinG: Double? = null,
    val potassiumMg: Double? = null,
    val calciumMg: Double? = null,
    val ironMg: Double? = null,
    val source: NutritionSource,
) {
    /** Amount of [nutrient] per 100 g, in [Nutrient.unit], or null if not reported. */
    fun per100g(nutrient: Nutrient): Double? = when (nutrient) {
        Nutrient.CALORIES -> caloriesKcal
        Nutrient.FAT -> fatG
        Nutrient.SAT_TRANS_FAT -> satTransFatG
        Nutrient.CHOLESTEROL -> cholesterolMg
        Nutrient.SODIUM -> sodiumMg
        Nutrient.CARBOHYDRATE -> carbohydrateG
        Nutrient.FIBRE -> fibreG
        Nutrient.SUGARS -> sugarsG
        Nutrient.PROTEIN -> proteinG
        Nutrient.POTASSIUM -> potassiumMg
        Nutrient.CALCIUM -> calciumMg
        Nutrient.IRON -> ironMg
    }
}

/**
 * A substitution for an ingredient (1.1): [originalAmount] [originalUnit] of
 * the ingredient can be replaced by the [SubstitutionPart]s that reference it.
 */
data class Substitution(
    val id: Long = 0,
    val ingredientId: Long,
    val originalAmount: Double,
    val originalUnit: String,
    /** True if the replacement also works in reverse. */
    val twoWay: Boolean = false,
    val note: String? = null,
    val source: SubstitutionSource,
    val seedKey: String? = null,
    /** Hidden by the user. */
    val hidden: Boolean = false,
    /**
     * Used once, where it was picked (an AI suggestion used "this time", #50 AC3): it never covers
     * a line on its own and doesn't show on the ingredient's screen.
     */
    val oneOff: Boolean = false,
)

/** One ingredient of a [Substitution]'s replacement (1.1). */
data class SubstitutionPart(
    val id: Long = 0,
    val substitutionId: Long,
    val ingredientId: Long,
    val amount: Double,
    val unit: String,
)

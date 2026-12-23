package com.asmahood.sous.engine.model

import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import kotlin.enums.EnumEntries

/**
 * Enum constants are stored by name in the database and the bundled seed, so
 * renaming or removing one breaks stored data. These lists pin every name.
 */
class EnumNamesTest {

    private fun EnumEntries<*>.names() = map { it.name }

    @Test
    fun `seed contract enums`() {
        TrackingMode.entries.names() shouldContainExactly listOf("EXACT", "LEVEL", "ALWAYS_ON_HAND")
        BaseUnit.entries.names() shouldContainExactly listOf("GRAM", "MILLILITRE", "EACH")
        Location.entries.names() shouldContainExactly listOf("PANTRY", "FRIDGE", "FREEZER")
        ShelfLifeSource.entries.names() shouldContainExactly listOf("HEALTH_CANADA", "FOODKEEPER", "SOUS_ESTIMATE", "CUSTOM")
        Protein.entries.names() shouldContainExactly listOf(
            "CHICKEN", "TURKEY", "BEEF", "PORK", "LAMB", "FISH", "SEAFOOD", "TOFU", "LEGUMES", "EGGS", "VEGETABLES", "NONE",
        )
        NutritionSource.entries.names() shouldContainExactly listOf("SEED", "SEED_LABEL", "USER")
    }

    @Test
    fun `recipe enums`() {
        RecipeType.entries.names() shouldContainExactly listOf(
            "MAIN", "SIDE", "SPICE_RUB", "MARINADE", "GLAZE", "DRESSING", "SNACK", "DESSERT", "SAUCE",
        )
        Seasoning.entries.names() shouldContainExactly listOf("NONE", "RUBBED", "MARINATED", "SEASONED", "GLAZED", "DRESSED", "SAUCED")
        RecipeSource.entries.names() shouldContainExactly listOf("MANUAL", "URL", "PHOTO", "AI")
        LibraryStatus.entries.names() shouldContainExactly listOf("LIBRARY", "TRIAL", "DISCARDED")
        SubstitutionSource.entries.names() shouldContainExactly listOf("SEED", "USER", "AI")
    }

    @Test
    fun `inventory enums`() {
        Level.entries.names() shouldContainExactly listOf("FULL", "LOW", "OUT")
        InventoryKind.entries.names() shouldContainExactly listOf("INGREDIENT", "LEFTOVER", "PREPARED")
        EventType.entries.names() shouldContainExactly
            listOf("ADD", "USE", "COOK", "EAT", "DISCARD", "MOVE", "ADJUST", "OPEN")
        DiscardReason.entries.names() shouldContainExactly listOf("EXPIRED", "SPOILED", "OTHER")
    }

    @Test
    fun `planning enums`() {
        MealStatus.entries.names() shouldContainExactly listOf("PLANNED", "COOKED")
        MealType.entries.names() shouldContainExactly listOf("LUNCH", "DINNER")
        SlotKind.entries.names() shouldContainExactly listOf("COOK", "LEFTOVERS", "SKIP")
        DishRole.entries.names() shouldContainExactly listOf("MAIN", "SIDE", "SEASONING", "SNACK", "DESSERT")
        Rating.entries.names() shouldContainExactly listOf("UP", "MEH", "DOWN")
    }

    @Test
    fun `nutrient enum`() {
        Nutrient.entries.names() shouldContainExactly listOf(
            "CALORIES", "FAT", "SAT_TRANS_FAT", "CHOLESTEROL", "SODIUM", "CARBOHYDRATE",
            "FIBRE", "SUGARS", "PROTEIN", "POTASSIUM", "CALCIUM", "IRON",
        )
    }
}

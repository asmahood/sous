package com.asmahood.sous.data.backup

import com.asmahood.sous.data.db.Converters
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryDismissalEntity
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.data.db.entity.TagEntity
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InstantSerializer
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.LocalDateSerializer
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Every Room table in an export, as rows keyed by column name. `ingredient_fts` is left out: it
 * is rebuilt from the ingredient and alias rows after an import.
 *
 * Ids and foreign keys are kept as they are, so links between rows survive. Values are JSON
 * primitives: numbers, booleans, enums by constant name (what Room stores), [Instant] and
 * [LocalDate] as ISO-8601 strings. `inventory_event.item_snapshot` is a JSON object, and
 * `recipe.photo_path` is the photo's zip entry (see [RecipeRow]).
 *
 * ## Reading a v1 file in a later database version
 *
 * These row classes are the format version 1 file, frozen. They are deliberately separate from
 * the Room entities, so changing an entity never changes what a v1 file means; only the
 * `toEntity()` mappers follow the entities. When the schema moves on:
 * - a new column: add the property to its row with a default (`= null`, or the value its
 *   migration fills in), so v1 files without it still decode;
 * - a new table: add its list here with `= emptyList()`;
 * - a removed or renamed column or table: keep the old property (or add `@JsonNames`) and
 *   translate it in `toEntity()`, the way the Room migration does;
 * - a renamed enum constant: enums are plain strings here, so map the old name in `toEntity()`.
 *
 * Only a change a v1 file can't express bumps [ExportFormat.FORMAT_VERSION], with an upgrade step
 * from v1. [ExportDocument.databaseVersion] records which schema the rows came from, so a reader
 * can apply version-specific fixes.
 */
@Serializable
data class ExportTables(
    // Catalog
    @SerialName("category") val category: List<CategoryRow>,
    @SerialName("ingredient") val ingredient: List<IngredientRow>,
    @SerialName("ingredient_alias") val ingredientAlias: List<IngredientAliasRow>,
    @SerialName("ingredient_unit") val ingredientUnit: List<IngredientUnitRow>,
    @SerialName("ingredient_nutrition") val ingredientNutrition: List<IngredientNutritionRow>,
    @SerialName("substitution") val substitution: List<SubstitutionRow>,
    @SerialName("substitution_part") val substitutionPart: List<SubstitutionPartRow>,
    // Recipes
    @SerialName("recipe") val recipe: List<RecipeRow>,
    @SerialName("recipe_ingredient") val recipeIngredient: List<RecipeIngredientRow>,
    @SerialName("recipe_step") val recipeStep: List<RecipeStepRow>,
    @SerialName("cuisine") val cuisine: List<CuisineRow>,
    @SerialName("recipe_cuisine") val recipeCuisine: List<RecipeCuisineRow>,
    @SerialName("tag") val tag: List<TagRow>,
    @SerialName("recipe_tag") val recipeTag: List<RecipeTagRow>,
    @SerialName("recipe_suits") val recipeSuits: List<RecipeSuitsRow>,
    @SerialName("cook_note") val cookNote: List<CookNoteRow>,
    // Inventory
    @SerialName("inventory_item") val inventoryItem: List<InventoryItemRow>,
    @SerialName("inventory_event") val inventoryEvent: List<InventoryEventRow>,
    // Grocery
    @SerialName("grocery_manual_item") val groceryManualItem: List<GroceryManualItemRow>,
    @SerialName("grocery_cart_entry") val groceryCartEntry: List<GroceryCartEntryRow>,
    @SerialName("grocery_dismissal") val groceryDismissal: List<GroceryDismissalRow>,
    @SerialName("grocery_buy_original") val groceryBuyOriginal: List<GroceryBuyOriginalRow>,
    // Planning & cooking
    @SerialName("meal") val meal: List<MealRow>,
    @SerialName("meal_dish") val mealDish: List<MealDishRow>,
    @SerialName("plan_slot") val planSlot: List<PlanSlotRow>,
    @SerialName("plan_slot_portions") val planSlotPortions: List<PlanSlotPortionsRow>,
    @SerialName("meal_substitution") val mealSubstitution: List<MealSubstitutionRow>,
)

// ---------------------------------------------------------------------------------------------
// Catalog

@Serializable
data class CategoryRow(
    @SerialName("id") val id: Long,
    @SerialName("name") val name: String,
    @SerialName("sort_order") val sortOrder: Int,
    @SerialName("default_tracking_mode") val defaultTrackingMode: String,
    @SerialName("default_base_unit") val defaultBaseUnit: String,
    @SerialName("default_location") val defaultLocation: String,
    @SerialName("default_pantry_days") val defaultPantryDays: Int?,
    @SerialName("default_fridge_days") val defaultFridgeDays: Int?,
    @SerialName("default_freezer_days") val defaultFreezerDays: Int?,
)

fun CategoryEntity.toRow() = CategoryRow(
    id = id,
    name = name,
    sortOrder = sortOrder,
    defaultTrackingMode = defaultTrackingMode.name,
    defaultBaseUnit = defaultBaseUnit.name,
    defaultLocation = defaultLocation.name,
    defaultPantryDays = defaultPantryDays,
    defaultFridgeDays = defaultFridgeDays,
    defaultFreezerDays = defaultFreezerDays,
)

fun CategoryRow.toEntity() = CategoryEntity(
    id = id,
    name = name,
    sortOrder = sortOrder,
    defaultTrackingMode = TrackingMode.valueOf(defaultTrackingMode),
    defaultBaseUnit = BaseUnit.valueOf(defaultBaseUnit),
    defaultLocation = Location.valueOf(defaultLocation),
    defaultPantryDays = defaultPantryDays,
    defaultFridgeDays = defaultFridgeDays,
    defaultFreezerDays = defaultFreezerDays,
)

@Serializable
data class IngredientRow(
    @SerialName("id") val id: Long,
    @SerialName("name") val name: String,
    @SerialName("category_id") val categoryId: Long,
    @SerialName("tracking_mode") val trackingMode: String,
    @SerialName("base_unit") val baseUnit: String,
    @SerialName("each_unit_name") val eachUnitName: String?,
    @SerialName("usual_location") val usualLocation: String,
    @SerialName("pantry_days") val pantryDays: Int?,
    @SerialName("fridge_days") val fridgeDays: Int?,
    @SerialName("freezer_days") val freezerDays: Int?,
    @SerialName("opened_days") val openedDays: Int?,
    @SerialName("opened_location") val openedLocation: String?,
    @SerialName("never_expires") val neverExpires: Boolean,
    @SerialName("shelf_life_source") val shelfLifeSource: String,
    @SerialName("protein") val protein: String?,
    @SerialName("keep_stocked_min") val keepStockedMin: Double?,
    @SerialName("seed_key") val seedKey: String?,
    @SerialName("user_modified") val userModified: Boolean,
)

fun IngredientEntity.toRow() = IngredientRow(
    id = id,
    name = name,
    categoryId = categoryId,
    trackingMode = trackingMode.name,
    baseUnit = baseUnit.name,
    eachUnitName = eachUnitName,
    usualLocation = usualLocation.name,
    pantryDays = pantryDays,
    fridgeDays = fridgeDays,
    freezerDays = freezerDays,
    openedDays = openedDays,
    openedLocation = openedLocation?.name,
    neverExpires = neverExpires,
    shelfLifeSource = shelfLifeSource.name,
    protein = protein?.name,
    keepStockedMin = keepStockedMin,
    seedKey = seedKey,
    userModified = userModified,
)

fun IngredientRow.toEntity() = IngredientEntity(
    id = id,
    name = name,
    categoryId = categoryId,
    trackingMode = TrackingMode.valueOf(trackingMode),
    baseUnit = BaseUnit.valueOf(baseUnit),
    eachUnitName = eachUnitName,
    usualLocation = Location.valueOf(usualLocation),
    pantryDays = pantryDays,
    fridgeDays = fridgeDays,
    freezerDays = freezerDays,
    openedDays = openedDays,
    openedLocation = openedLocation?.let(Location::valueOf),
    neverExpires = neverExpires,
    shelfLifeSource = ShelfLifeSource.valueOf(shelfLifeSource),
    protein = protein?.let(Protein::valueOf),
    keepStockedMin = keepStockedMin,
    seedKey = seedKey,
    userModified = userModified,
)

@Serializable
data class IngredientAliasRow(
    @SerialName("id") val id: Long,
    @SerialName("ingredient_id") val ingredientId: Long,
    @SerialName("alias") val alias: String,
    @SerialName("is_seeded") val isSeeded: Boolean,
)

fun IngredientAliasEntity.toRow() =
    IngredientAliasRow(id = id, ingredientId = ingredientId, alias = alias, isSeeded = isSeeded)

fun IngredientAliasRow.toEntity() =
    IngredientAliasEntity(id = id, ingredientId = ingredientId, alias = alias, isSeeded = isSeeded)

@Serializable
data class IngredientUnitRow(
    @SerialName("id") val id: Long,
    @SerialName("ingredient_id") val ingredientId: Long,
    @SerialName("unit") val unit: String,
    @SerialName("factor") val factor: Double,
    @SerialName("is_seeded") val isSeeded: Boolean,
)

fun IngredientUnitEntity.toRow() =
    IngredientUnitRow(id = id, ingredientId = ingredientId, unit = unit, factor = factor, isSeeded = isSeeded)

fun IngredientUnitRow.toEntity() =
    IngredientUnitEntity(id = id, ingredientId = ingredientId, unit = unit, factor = factor, isSeeded = isSeeded)

@Serializable
data class IngredientNutritionRow(
    @SerialName("ingredient_id") val ingredientId: Long,
    @SerialName("cnf_food_code") val cnfFoodCode: Int?,
    @SerialName("cnf_food_name") val cnfFoodName: String?,
    @SerialName("serving_grams") val servingGrams: Double?,
    @SerialName("calories_kcal") val caloriesKcal: Double?,
    @SerialName("fat_g") val fatG: Double?,
    @SerialName("sat_trans_fat_g") val satTransFatG: Double?,
    @SerialName("cholesterol_mg") val cholesterolMg: Double?,
    @SerialName("sodium_mg") val sodiumMg: Double?,
    @SerialName("carbohydrate_g") val carbohydrateG: Double?,
    @SerialName("fibre_g") val fibreG: Double?,
    @SerialName("sugars_g") val sugarsG: Double?,
    @SerialName("protein_g") val proteinG: Double?,
    @SerialName("potassium_mg") val potassiumMg: Double?,
    @SerialName("calcium_mg") val calciumMg: Double?,
    @SerialName("iron_mg") val ironMg: Double?,
    @SerialName("source") val source: String,
)

fun IngredientNutritionEntity.toRow() = IngredientNutritionRow(
    ingredientId = ingredientId,
    cnfFoodCode = cnfFoodCode,
    cnfFoodName = cnfFoodName,
    servingGrams = servingGrams,
    caloriesKcal = caloriesKcal,
    fatG = fatG,
    satTransFatG = satTransFatG,
    cholesterolMg = cholesterolMg,
    sodiumMg = sodiumMg,
    carbohydrateG = carbohydrateG,
    fibreG = fibreG,
    sugarsG = sugarsG,
    proteinG = proteinG,
    potassiumMg = potassiumMg,
    calciumMg = calciumMg,
    ironMg = ironMg,
    source = source.name,
)

fun IngredientNutritionRow.toEntity() = IngredientNutritionEntity(
    ingredientId = ingredientId,
    cnfFoodCode = cnfFoodCode,
    cnfFoodName = cnfFoodName,
    servingGrams = servingGrams,
    caloriesKcal = caloriesKcal,
    fatG = fatG,
    satTransFatG = satTransFatG,
    cholesterolMg = cholesterolMg,
    sodiumMg = sodiumMg,
    carbohydrateG = carbohydrateG,
    fibreG = fibreG,
    sugarsG = sugarsG,
    proteinG = proteinG,
    potassiumMg = potassiumMg,
    calciumMg = calciumMg,
    ironMg = ironMg,
    source = NutritionSource.valueOf(source),
)

@Serializable
data class SubstitutionRow(
    @SerialName("id") val id: Long,
    @SerialName("ingredient_id") val ingredientId: Long,
    @SerialName("original_amount") val originalAmount: Double,
    @SerialName("original_unit") val originalUnit: String,
    @SerialName("two_way") val twoWay: Boolean,
    @SerialName("note") val note: String?,
    @SerialName("source") val source: String,
    @SerialName("seed_key") val seedKey: String?,
    @SerialName("hidden") val hidden: Boolean,
    /** Since database version 5; files written before it lack it. */
    @SerialName("one_off") val oneOff: Boolean = false,
)

fun SubstitutionEntity.toRow() = SubstitutionRow(
    id = id,
    ingredientId = ingredientId,
    originalAmount = originalAmount,
    originalUnit = originalUnit,
    twoWay = twoWay,
    note = note,
    source = source.name,
    seedKey = seedKey,
    hidden = hidden,
    oneOff = oneOff,
)

fun SubstitutionRow.toEntity() = SubstitutionEntity(
    id = id,
    ingredientId = ingredientId,
    originalAmount = originalAmount,
    originalUnit = originalUnit,
    twoWay = twoWay,
    note = note,
    source = SubstitutionSource.valueOf(source),
    seedKey = seedKey,
    hidden = hidden,
    oneOff = oneOff,
)

@Serializable
data class SubstitutionPartRow(
    @SerialName("id") val id: Long,
    @SerialName("substitution_id") val substitutionId: Long,
    @SerialName("ingredient_id") val ingredientId: Long,
    @SerialName("amount") val amount: Double,
    @SerialName("unit") val unit: String,
)

fun SubstitutionPartEntity.toRow() = SubstitutionPartRow(
    id = id,
    substitutionId = substitutionId,
    ingredientId = ingredientId,
    amount = amount,
    unit = unit,
)

fun SubstitutionPartRow.toEntity() = SubstitutionPartEntity(
    id = id,
    substitutionId = substitutionId,
    ingredientId = ingredientId,
    amount = amount,
    unit = unit,
)

// ---------------------------------------------------------------------------------------------
// Recipes

/**
 * [photoPath] is the photo's zip entry (`photos/<file>`), not the absolute path the database
 * stores: that path differs between devices, and between Sous and Sous Dev.
 */
@Serializable
data class RecipeRow(
    @SerialName("id") val id: Long,
    @SerialName("name") val name: String,
    @SerialName("type") val type: String,
    @SerialName("servings") val servings: Int,
    @SerialName("prep_minutes") val prepMinutes: Int?,
    @SerialName("cook_minutes") val cookMinutes: Int?,
    @SerialName("photo_path") val photoPath: String?,
    @SerialName("main_protein") val mainProtein: String?,
    @SerialName("leftovers_keep_days") val leftoversKeepDays: Int?,
    @SerialName("freezes_well") val freezesWell: Boolean,
    @SerialName("seasoning") val seasoning: String,
    @SerialName("marinate_min_hours") val marinateMinHours: Double?,
    @SerialName("marinate_max_hours") val marinateMaxHours: Double?,
    /** Added in database version 7 (#387): what a main or side comes with; absent in older files. */
    @SerialName("default_seasoning_id") val defaultSeasoningId: Long? = null,
    /** Added in database version 7 (#387): [LibraryStatus] by name; older files hold only library recipes. */
    @SerialName("library_status") val libraryStatus: String = "LIBRARY",
    @SerialName("source") val source: String,
    @SerialName("source_url") val sourceUrl: String?,
    @Serializable(with = InstantSerializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @Serializable(with = InstantSerializer::class)
    @SerialName("updated_at") val updatedAt: Instant,
)

/** The photo at [photoPath] as stored in the database becomes its [ExportFormat.photoEntry]. */
fun RecipeEntity.toRow() = RecipeRow(
    id = id,
    name = name,
    type = type.name,
    servings = servings,
    prepMinutes = prepMinutes,
    cookMinutes = cookMinutes,
    photoPath = photoPath?.let(ExportFormat::photoEntry),
    mainProtein = mainProtein?.name,
    leftoversKeepDays = leftoversKeepDays,
    freezesWell = freezesWell,
    seasoning = seasoning.name,
    marinateMinHours = marinateMinHours,
    marinateMaxHours = marinateMaxHours,
    defaultSeasoningId = defaultSeasoningId,
    libraryStatus = libraryStatus.name,
    source = source.name,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/** The photo's zip entry becomes a path in [photosDir], where the importer puts the file. */
fun RecipeRow.toEntity(photosDir: File) = RecipeEntity(
    id = id,
    name = name,
    type = RecipeType.valueOf(type),
    servings = servings,
    prepMinutes = prepMinutes,
    cookMinutes = cookMinutes,
    photoPath = photoPath?.let { File(photosDir, ExportFormat.photoFileName(it)).path },
    mainProtein = mainProtein?.let(Protein::valueOf),
    leftoversKeepDays = leftoversKeepDays,
    freezesWell = freezesWell,
    // A seasoning its type can't have (a side's Rubbed or Marinated from before version 6, #364) is mapped as the migration does.
    seasoning = SeasoningRules.normalise(RecipeType.valueOf(type), Seasoning.valueOf(seasoning)),
    marinateMinHours = marinateMinHours,
    marinateMaxHours = marinateMaxHours,
    defaultSeasoningId = defaultSeasoningId,
    libraryStatus = LibraryStatus.valueOf(libraryStatus),
    source = RecipeSource.valueOf(source),
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

@Serializable
data class RecipeIngredientRow(
    @SerialName("id") val id: Long,
    @SerialName("recipe_id") val recipeId: Long,
    @SerialName("position") val position: Int,
    @SerialName("original_text") val originalText: String,
    @SerialName("ingredient_id") val ingredientId: Long,
    @SerialName("amount") val amount: Double?,
    @SerialName("unit") val unit: String?,
    @SerialName("prep_note") val prepNote: String?,
    @SerialName("optional") val optional: Boolean,
)

fun RecipeIngredientEntity.toRow() = RecipeIngredientRow(
    id = id,
    recipeId = recipeId,
    position = position,
    originalText = originalText,
    ingredientId = ingredientId,
    amount = amount,
    unit = unit,
    prepNote = prepNote,
    optional = optional,
)

fun RecipeIngredientRow.toEntity() = RecipeIngredientEntity(
    id = id,
    recipeId = recipeId,
    position = position,
    originalText = originalText,
    ingredientId = ingredientId,
    amount = amount,
    unit = unit,
    prepNote = prepNote,
    optional = optional,
)

@Serializable
data class RecipeStepRow(
    @SerialName("id") val id: Long,
    @SerialName("recipe_id") val recipeId: Long,
    @SerialName("position") val position: Int,
    @SerialName("text") val text: String,
)

fun RecipeStepEntity.toRow() = RecipeStepRow(id = id, recipeId = recipeId, position = position, text = text)

fun RecipeStepRow.toEntity() = RecipeStepEntity(id = id, recipeId = recipeId, position = position, text = text)

@Serializable
data class CuisineRow(
    @SerialName("id") val id: Long,
    @SerialName("name") val name: String,
    @SerialName("is_seeded") val isSeeded: Boolean,
)

fun CuisineEntity.toRow() = CuisineRow(id = id, name = name, isSeeded = isSeeded)

fun CuisineRow.toEntity() = CuisineEntity(id = id, name = name, isSeeded = isSeeded)

@Serializable
data class RecipeCuisineRow(
    @SerialName("recipe_id") val recipeId: Long,
    @SerialName("cuisine_id") val cuisineId: Long,
)

fun RecipeCuisineEntity.toRow() = RecipeCuisineRow(recipeId = recipeId, cuisineId = cuisineId)

fun RecipeCuisineRow.toEntity() = RecipeCuisineEntity(recipeId = recipeId, cuisineId = cuisineId)

@Serializable
data class TagRow(
    @SerialName("id") val id: Long,
    @SerialName("name") val name: String,
)

fun TagEntity.toRow() = TagRow(id = id, name = name)

fun TagRow.toEntity() = TagEntity(id = id, name = name)

@Serializable
data class RecipeTagRow(
    @SerialName("recipe_id") val recipeId: Long,
    @SerialName("tag_id") val tagId: Long,
)

fun RecipeTagEntity.toRow() = RecipeTagRow(recipeId = recipeId, tagId = tagId)

fun RecipeTagRow.toEntity() = RecipeTagEntity(recipeId = recipeId, tagId = tagId)

@Serializable
data class RecipeSuitsRow(
    @SerialName("recipe_id") val recipeId: Long,
    @SerialName("protein") val protein: String,
)

fun RecipeSuitsEntity.toRow() = RecipeSuitsRow(recipeId = recipeId, protein = protein.name)

fun RecipeSuitsRow.toEntity() = RecipeSuitsEntity(recipeId = recipeId, protein = Protein.valueOf(protein))

@Serializable
data class CookNoteRow(
    @SerialName("id") val id: Long,
    @SerialName("recipe_id") val recipeId: Long,
    @SerialName("meal_id") val mealId: Long?,
    @SerialName("text") val text: String,
    @Serializable(with = InstantSerializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @Serializable(with = InstantSerializer::class)
    @SerialName("updated_at") val updatedAt: Instant,
)

fun CookNoteEntity.toRow() = CookNoteRow(
    id = id,
    recipeId = recipeId,
    mealId = mealId,
    text = text,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun CookNoteRow.toEntity() = CookNoteEntity(
    id = id,
    recipeId = recipeId,
    mealId = mealId,
    text = text,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

// ---------------------------------------------------------------------------------------------
// Inventory

@Serializable
data class InventoryItemRow(
    @SerialName("id") val id: Long,
    @SerialName("kind") val kind: String,
    @SerialName("ingredient_id") val ingredientId: Long?,
    @SerialName("meal_id") val mealId: Long?,
    @SerialName("recipe_id") val recipeId: Long?,
    @SerialName("name") val name: String?,
    @SerialName("location") val location: String,
    @SerialName("amount") val amount: Double?,
    @SerialName("level") val level: String?,
    @Serializable(with = LocalDateSerializer::class)
    @SerialName("use_by") val useBy: LocalDate?,
    @SerialName("use_by_user_set") val useByUserSet: Boolean,
    @Serializable(with = InstantSerializer::class)
    @SerialName("added_at") val addedAt: Instant,
    @Serializable(with = InstantSerializer::class)
    @SerialName("opened_at") val openedAt: Instant?,
    @Serializable(with = InstantSerializer::class)
    @SerialName("frozen_at") val frozenAt: Instant?,
)

fun InventoryItemEntity.toRow() = InventoryItemRow(
    id = id,
    kind = kind.name,
    ingredientId = ingredientId,
    mealId = mealId,
    recipeId = recipeId,
    name = name,
    location = location.name,
    amount = amount,
    level = level?.name,
    useBy = useBy,
    useByUserSet = useByUserSet,
    addedAt = addedAt,
    openedAt = openedAt,
    frozenAt = frozenAt,
)

fun InventoryItemRow.toEntity() = InventoryItemEntity(
    id = id,
    kind = InventoryKind.valueOf(kind),
    ingredientId = ingredientId,
    mealId = mealId,
    recipeId = recipeId,
    name = name,
    location = Location.valueOf(location),
    amount = amount,
    level = level?.let(Level::valueOf),
    useBy = useBy,
    useByUserSet = useByUserSet,
    addedAt = addedAt,
    openedAt = openedAt,
    frozenAt = frozenAt,
)

/** [itemSnapshot] is the stored snapshot JSON as an object, not a string inside a string. */
@Serializable
data class InventoryEventRow(
    @SerialName("id") val id: Long,
    @Serializable(with = InstantSerializer::class)
    @SerialName("occurred_at") val occurredAt: Instant,
    @SerialName("type") val type: String,
    @SerialName("inventory_item_id") val inventoryItemId: Long?,
    @SerialName("ingredient_id") val ingredientId: Long?,
    @SerialName("meal_id") val mealId: Long?,
    @SerialName("amount_delta") val amountDelta: Double?,
    @SerialName("level_after") val levelAfter: String?,
    @SerialName("location_from") val locationFrom: String?,
    @SerialName("location_to") val locationTo: String?,
    @SerialName("discard_reason") val discardReason: String?,
    @SerialName("was_use_soon") val wasUseSoon: Boolean,
    @SerialName("item_snapshot") val itemSnapshot: JsonElement?,
    @SerialName("action_id") val actionId: String,
)

/** The snapshot column's own encoding, so a snapshot exports exactly as the database holds it. */
private val snapshotConverters = Converters()

fun InventoryEventEntity.toRow() = InventoryEventRow(
    id = id,
    occurredAt = occurredAt,
    type = type.name,
    inventoryItemId = inventoryItemId,
    ingredientId = ingredientId,
    mealId = mealId,
    amountDelta = amountDelta,
    levelAfter = levelAfter?.name,
    locationFrom = locationFrom?.name,
    locationTo = locationTo?.name,
    discardReason = discardReason?.name,
    wasUseSoon = wasUseSoon,
    itemSnapshot = snapshotConverters.inventoryItemToJson(itemSnapshot)?.let(Json::parseToJsonElement),
    actionId = actionId,
)

fun InventoryEventRow.toEntity() = InventoryEventEntity(
    id = id,
    occurredAt = occurredAt,
    type = EventType.valueOf(type),
    inventoryItemId = inventoryItemId,
    ingredientId = ingredientId,
    mealId = mealId,
    amountDelta = amountDelta,
    levelAfter = levelAfter?.let(Level::valueOf),
    locationFrom = locationFrom?.let(Location::valueOf),
    locationTo = locationTo?.let(Location::valueOf),
    discardReason = discardReason?.let(DiscardReason::valueOf),
    wasUseSoon = wasUseSoon,
    itemSnapshot = itemSnapshot?.let { snapshotConverters.jsonToInventoryItem(it.toString()) },
    actionId = actionId,
)

// ---------------------------------------------------------------------------------------------
// Grocery

@Serializable
data class GroceryManualItemRow(
    @SerialName("id") val id: Long,
    @SerialName("ingredient_id") val ingredientId: Long?,
    @SerialName("text") val text: String?,
    @SerialName("amount") val amount: Double?,
    @SerialName("unit") val unit: String?,
    @SerialName("note") val note: String?,
    @SerialName("recipe_id") val recipeId: Long?,
    @Serializable(with = InstantSerializer::class)
    @SerialName("created_at") val createdAt: Instant,
)

fun GroceryManualItemEntity.toRow() = GroceryManualItemRow(
    id = id,
    ingredientId = ingredientId,
    text = text,
    amount = amount,
    unit = unit,
    note = note,
    recipeId = recipeId,
    createdAt = createdAt,
)

fun GroceryManualItemRow.toEntity() = GroceryManualItemEntity(
    id = id,
    ingredientId = ingredientId,
    text = text,
    amount = amount,
    unit = unit,
    note = note,
    recipeId = recipeId,
    createdAt = createdAt,
)

@Serializable
data class GroceryCartEntryRow(
    @SerialName("id") val id: Long,
    @SerialName("ingredient_id") val ingredientId: Long?,
    @SerialName("manual_item_id") val manualItemId: Long?,
    @SerialName("amount_bought") val amountBought: Double?,
    @SerialName("unit") val unit: String?,
    @Serializable(with = InstantSerializer::class)
    @SerialName("ticked_at") val tickedAt: Instant,
)

fun GroceryCartEntryEntity.toRow() = GroceryCartEntryRow(
    id = id,
    ingredientId = ingredientId,
    manualItemId = manualItemId,
    amountBought = amountBought,
    unit = unit,
    tickedAt = tickedAt,
)

fun GroceryCartEntryRow.toEntity() = GroceryCartEntryEntity(
    id = id,
    ingredientId = ingredientId,
    manualItemId = manualItemId,
    amountBought = amountBought,
    unit = unit,
    tickedAt = tickedAt,
)

@Serializable
data class GroceryDismissalRow(
    @SerialName("ingredient_id") val ingredientId: Long,
    @SerialName("dismissed_shortfall") val dismissedShortfall: Double?,
    @SerialName("dismissed_level") val dismissedLevel: String?,
    @Serializable(with = InstantSerializer::class)
    @SerialName("dismissed_at") val dismissedAt: Instant,
)

fun GroceryDismissalEntity.toRow() = GroceryDismissalRow(
    ingredientId = ingredientId,
    dismissedShortfall = dismissedShortfall,
    dismissedLevel = dismissedLevel?.name,
    dismissedAt = dismissedAt,
)

fun GroceryDismissalRow.toEntity() = GroceryDismissalEntity(
    ingredientId = ingredientId,
    dismissedShortfall = dismissedShortfall,
    dismissedLevel = dismissedLevel?.let(Level::valueOf),
    dismissedAt = dismissedAt,
)

@Serializable
data class GroceryBuyOriginalRow(
    @SerialName("meal_id") val mealId: Long,
    @SerialName("ingredient_id") val ingredientId: Long,
)

fun GroceryBuyOriginalEntity.toRow() = GroceryBuyOriginalRow(mealId = mealId, ingredientId = ingredientId)

fun GroceryBuyOriginalRow.toEntity() = GroceryBuyOriginalEntity(mealId = mealId, ingredientId = ingredientId)

// ---------------------------------------------------------------------------------------------
// Planning & cooking

@Serializable
data class MealRow(
    @SerialName("id") val id: Long,
    @SerialName("status") val status: String,
    @SerialName("portions") val portions: Int,
    @SerialName("leftover_portions") val leftoverPortions: Int?,
    @Serializable(with = InstantSerializer::class)
    @SerialName("cooked_at") val cookedAt: Instant?,
    @SerialName("rating_dismissed") val ratingDismissed: Boolean,
    @Serializable(with = InstantSerializer::class)
    @SerialName("created_at") val createdAt: Instant,
)

fun MealEntity.toRow() = MealRow(
    id = id,
    status = status.name,
    portions = portions,
    leftoverPortions = leftoverPortions,
    cookedAt = cookedAt,
    ratingDismissed = ratingDismissed,
    createdAt = createdAt,
)

fun MealRow.toEntity() = MealEntity(
    id = id,
    status = MealStatus.valueOf(status),
    portions = portions,
    leftoverPortions = leftoverPortions,
    cookedAt = cookedAt,
    ratingDismissed = ratingDismissed,
    createdAt = createdAt,
)

@Serializable
data class MealDishRow(
    @SerialName("id") val id: Long,
    @SerialName("meal_id") val mealId: Long,
    @SerialName("recipe_id") val recipeId: Long?,
    @SerialName("recipe_name") val recipeName: String,
    @SerialName("role") val role: String,
    @SerialName("rating") val rating: String?,
    @Serializable(with = InstantSerializer::class)
    @SerialName("rated_at") val ratedAt: Instant?,
    /** Added in database version 6 (#364); absent in older files, where null means the main. */
    @SerialName("for_dish_id") val forDishId: Long? = null,
)

fun MealDishEntity.toRow() = MealDishRow(
    id = id,
    mealId = mealId,
    recipeId = recipeId,
    recipeName = recipeName,
    role = role.name,
    rating = rating?.name,
    ratedAt = ratedAt,
    forDishId = forDishId,
)

fun MealDishRow.toEntity() = MealDishEntity(
    id = id,
    mealId = mealId,
    recipeId = recipeId,
    recipeName = recipeName,
    role = DishRole.valueOf(role),
    rating = rating?.let(Rating::valueOf),
    ratedAt = ratedAt,
    forDishId = forDishId,
)

@Serializable
data class PlanSlotRow(
    @Serializable(with = LocalDateSerializer::class)
    @SerialName("date") val date: LocalDate,
    @SerialName("meal_type") val mealType: String,
    @SerialName("kind") val kind: String,
    @SerialName("meal_id") val mealId: Long?,
    @SerialName("portions") val portions: Int?,
    @Serializable(with = InstantSerializer::class)
    @SerialName("consumed_at") val consumedAt: Instant?,
)

fun PlanSlotEntity.toRow() = PlanSlotRow(
    date = date,
    mealType = mealType.name,
    kind = kind.name,
    mealId = mealId,
    portions = portions,
    consumedAt = consumedAt,
)

fun PlanSlotRow.toEntity() = PlanSlotEntity(
    date = date,
    mealType = MealType.valueOf(mealType),
    kind = SlotKind.valueOf(kind),
    mealId = mealId,
    portions = portions,
    consumedAt = consumedAt,
)

@Serializable
data class PlanSlotPortionsRow(
    @Serializable(with = LocalDateSerializer::class)
    @SerialName("date") val date: LocalDate,
    @SerialName("meal_type") val mealType: String,
    @SerialName("portions") val portions: Int,
)

fun PlanSlotPortionsEntity.toRow() =
    PlanSlotPortionsRow(date = date, mealType = mealType.name, portions = portions)

fun PlanSlotPortionsRow.toEntity() =
    PlanSlotPortionsEntity(date = date, mealType = MealType.valueOf(mealType), portions = portions)

@Serializable
data class MealSubstitutionRow(
    @SerialName("meal_id") val mealId: Long,
    @SerialName("recipe_ingredient_id") val recipeIngredientId: Long,
    @SerialName("substitution_id") val substitutionId: Long?,
)

fun MealSubstitutionEntity.toRow() = MealSubstitutionRow(
    mealId = mealId,
    recipeIngredientId = recipeIngredientId,
    substitutionId = substitutionId,
)

fun MealSubstitutionRow.toEntity() = MealSubstitutionEntity(
    mealId = mealId,
    recipeIngredientId = recipeIngredientId,
    substitutionId = substitutionId,
)

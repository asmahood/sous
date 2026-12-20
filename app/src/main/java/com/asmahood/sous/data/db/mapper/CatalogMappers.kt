package com.asmahood.sous.data.db.mapper

import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientAlias
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.model.SubstitutionPart

fun CategoryEntity.toModel() = Category(
    id = id,
    name = name,
    sortOrder = sortOrder,
    defaultTrackingMode = defaultTrackingMode,
    defaultBaseUnit = defaultBaseUnit,
    defaultLocation = defaultLocation,
    defaultPantryDays = defaultPantryDays,
    defaultFridgeDays = defaultFridgeDays,
    defaultFreezerDays = defaultFreezerDays,
)

fun Category.toEntity() = CategoryEntity(
    id = id,
    name = name,
    sortOrder = sortOrder,
    defaultTrackingMode = defaultTrackingMode,
    defaultBaseUnit = defaultBaseUnit,
    defaultLocation = defaultLocation,
    defaultPantryDays = defaultPantryDays,
    defaultFridgeDays = defaultFridgeDays,
    defaultFreezerDays = defaultFreezerDays,
)

fun IngredientEntity.toModel() = Ingredient(
    id = id,
    name = name,
    categoryId = categoryId,
    trackingMode = trackingMode,
    baseUnit = baseUnit,
    eachUnitName = eachUnitName,
    usualLocation = usualLocation,
    pantryDays = pantryDays,
    fridgeDays = fridgeDays,
    freezerDays = freezerDays,
    openedDays = openedDays,
    openedLocation = openedLocation,
    neverExpires = neverExpires,
    shelfLifeSource = shelfLifeSource,
    protein = protein,
    keepStockedMin = keepStockedMin,
    seedKey = seedKey,
    userModified = userModified,
)

fun Ingredient.toEntity() = IngredientEntity(
    id = id,
    name = name,
    categoryId = categoryId,
    trackingMode = trackingMode,
    baseUnit = baseUnit,
    eachUnitName = eachUnitName,
    usualLocation = usualLocation,
    pantryDays = pantryDays,
    fridgeDays = fridgeDays,
    freezerDays = freezerDays,
    openedDays = openedDays,
    openedLocation = openedLocation,
    neverExpires = neverExpires,
    shelfLifeSource = shelfLifeSource,
    protein = protein,
    keepStockedMin = keepStockedMin,
    seedKey = seedKey,
    userModified = userModified,
)

fun IngredientAliasEntity.toModel() =
    IngredientAlias(id = id, ingredientId = ingredientId, alias = alias, isSeeded = isSeeded)

fun IngredientAlias.toEntity() =
    IngredientAliasEntity(id = id, ingredientId = ingredientId, alias = alias, isSeeded = isSeeded)

fun IngredientUnitEntity.toModel() =
    IngredientUnit(id = id, ingredientId = ingredientId, unit = unit, factor = factor, isSeeded = isSeeded)

fun IngredientUnit.toEntity() =
    IngredientUnitEntity(id = id, ingredientId = ingredientId, unit = unit, factor = factor, isSeeded = isSeeded)

fun IngredientNutritionEntity.toModel() = IngredientNutrition(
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
    source = source,
)

fun IngredientNutrition.toEntity() = IngredientNutritionEntity(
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
    source = source,
)

fun SubstitutionEntity.toModel() = Substitution(
    id = id,
    ingredientId = ingredientId,
    originalAmount = originalAmount,
    originalUnit = originalUnit,
    twoWay = twoWay,
    note = note,
    source = source,
    seedKey = seedKey,
    hidden = hidden,
    oneOff = oneOff,
)

fun Substitution.toEntity() = SubstitutionEntity(
    id = id,
    ingredientId = ingredientId,
    originalAmount = originalAmount,
    originalUnit = originalUnit,
    twoWay = twoWay,
    note = note,
    source = source,
    seedKey = seedKey,
    hidden = hidden,
    oneOff = oneOff,
)

fun SubstitutionPartEntity.toModel() = SubstitutionPart(
    id = id,
    substitutionId = substitutionId,
    ingredientId = ingredientId,
    amount = amount,
    unit = unit,
)

fun SubstitutionPart.toEntity() = SubstitutionPartEntity(
    id = id,
    substitutionId = substitutionId,
    ingredientId = ingredientId,
    amount = amount,
    unit = unit,
)

package com.asmahood.sous.ui.week

import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.DraftSession
import com.asmahood.sous.data.week.WeekDraft
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.ClashKind
import com.asmahood.sous.engine.plan.DraftSummary
import com.asmahood.sous.engine.plan.LeftoverFill
import com.asmahood.sous.engine.plan.LeftoverSlot
import com.asmahood.sous.engine.plan.SessionCandidate
import com.asmahood.sous.engine.plan.VarietyClash
import com.asmahood.sous.engine.scaling.ScaledRecipe
import com.asmahood.sous.engine.score.Score
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.TODAY
import java.time.LocalDate
import java.time.ZoneOffset

private val NOW = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC)

internal fun day(offset: Long): LocalDate = TODAY.plusDays(offset)

internal fun ingredient(id: Long, name: String) = Ingredient(
    id = id,
    name = name,
    categoryId = 1,
    trackingMode = TrackingMode.EXACT,
    baseUnit = BaseUnit.GRAM,
    usualLocation = Location.FRIDGE,
    shelfLifeSource = ShelfLifeSource.FOODKEEPER,
)

internal fun batch(id: Long, ingredientId: Long, useBy: LocalDate) = InventoryItem(
    id = id,
    kind = InventoryKind.INGREDIENT,
    ingredientId = ingredientId,
    location = Location.FRIDGE,
    amount = 200.0,
    useBy = useBy,
    addedAt = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC),
)

internal fun candidate(
    id: Long,
    name: String,
    portions: Int,
    bucket: Bucket = Bucket.READY,
    missing: List<Ingredient> = emptyList(),
    leftovers: List<LeftoverSlot> = emptyList(),
    clashes: List<VarietyClash> = emptyList(),
    keepDays: Int? = null,
) = SessionCandidate(
    scored = ScoredRecipe(
        RecipeMatch(
            recipe = ScaledRecipe(Recipe(id = id, name = name, type = RecipeType.MAIN, servings = 4, leftoversKeepDays = keepDays, source = RecipeSource.MANUAL, createdAt = NOW, updatedAt = NOW), portions, portions / 4.0, emptyList()),
            lines = emptyList(),
            missing = missing,
            bucket = bucket,
            caveats = emptyList(),
        ),
        Score(0.0, emptyList(), emptyList()),
    ),
    portions = portions,
    leftovers = LeftoverFill(leftovers, 0),
    clashes = clashes,
)

internal fun side(id: Long, name: String, keepDays: Int? = null) =
    Recipe(id = id, name = name, type = RecipeType.SIDE, servings = 4, leftoversKeepDays = keepDays, source = RecipeSource.MANUAL, createdAt = NOW, updatedAt = NOW)

internal val coriander = ingredient(10, "Coriander")
internal val spinach = ingredient(11, "Spinach")
internal val cream = ingredient(12, "Cream")

/** Beef chili tonight (5 portions: tomorrow's lunch and dinner, 1 spare), swappable for Chickpea curry. */
internal val chili = candidate(1, "Beef chili", 5, leftovers = listOf(LeftoverSlot(day(1), LUNCH, 1), LeftoverSlot(day(1), DINNER, 2)))
internal val curry = candidate(
    2,
    "Chickpea curry",
    4,
    bucket = Bucket.ALMOST,
    missing = listOf(coriander),
    clashes = listOf(VarietyClash(ClashKind.CUISINE, day(2))),
)

/** Beef stew on day 2, locked, with no alternatives and a protein clash with tonight. */
internal val stew = candidate(3, "Beef stew", 2, clashes = listOf(VarietyClash(ClashKind.PROTEIN, day(0))))

/**
 * Four days from TODAY: Beef chili tonight (its leftovers tomorrow), Beef stew locked on day 2,
 * nothing to propose on day 3. The plan has Toast for today's lunch (see [planWithToast]).
 */
internal fun sampleDraft(
    sessions: List<DraftSession> = listOf(
        DraftSession(day(0), chili, listOf(chili, curry), leftovers = chili.leftovers.slots, unassignedPortions = 1),
        DraftSession(day(2), stew, listOf(stew), leftovers = emptyList(), locked = true),
    ),
) = WeekDraft(
    kitchen = PlanFixture().kitchen(ingredients = listOf(coriander, spinach, cream)).snapshot,
    dates = (0L until 4L).map(::day).toSet(),
    cookDinners = setOf(day(0), day(2), day(3)),
    sessions = sessions,
    kept = emptyList(),
    noCandidate = listOf(day(3)),
    gaps = listOf(SlotRef(day(2), LUNCH), SlotRef(day(3), LUNCH)),
    summary = DraftSummary(
        groceryItems = listOf(coriander),
        useSoonUsed = listOf(batch(100, spinach.id, day(1))),
        useSoonStillUsable = listOf(batch(100, spinach.id, day(1)), batch(101, cream.id, day(2))),
    ),
)

/** The plan holding Toast for today's lunch. */
internal fun planWithToast() = PlanFixture().apply {
    meal(50, "Toast")
    cook(50, 0, MealType.LUNCH)
}

package com.asmahood.sous.engine.grocery

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.GroceryCartEntry
import com.asmahood.sous.engine.model.GroceryDismissal
import com.asmahood.sous.engine.model.GroceryManualItem
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

class GroceryListAssemblerTest {

    private val t0: Instant = Instant.parse("2026-12-01T12:00:00Z")
    private fun at(minutes: Long): Instant = t0.plusSeconds(minutes * 60)

    private val produce = category(1, "Produce", 1)
    private val meat = category(2, "Meat & Poultry", 2)
    private val dairy = category(4, "Dairy & Eggs", 4)
    private val spices = category(6, "Spices & Seasonings", 6)
    private val other = category(10, "Other", 10)
    private val categories = listOf(produce, meat, dairy, spices, other)

    private val chicken = ingredient(1, "Chicken thighs", meat.id)
    private val eggs = ingredient(2, "Eggs", dairy.id, baseUnit = BaseUnit.EACH, eachUnitName = "egg")
    private val flour = ingredient(3, "Flour", 5)
    private val paprika = ingredient(4, "Paprika", spices.id, trackingMode = TrackingMode.LEVEL)
    private val onion = ingredient(5, "onion", produce.id, baseUnit = BaseUnit.EACH)
    private val apple = ingredient(6, "Apples", produce.id, baseUnit = BaseUnit.EACH)
    private val catalog = listOf(chicken, eggs, flour, paprika, onion, apple)

    private fun category(id: Long, name: String, sortOrder: Int) = Category(
        id = id,
        name = name,
        sortOrder = sortOrder,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.GRAM,
        defaultLocation = Location.PANTRY,
    )

    private fun ingredient(
        id: Long,
        name: String,
        categoryId: Long,
        baseUnit: BaseUnit = BaseUnit.GRAM,
        eachUnitName: String? = null,
        trackingMode: TrackingMode = TrackingMode.EXACT,
    ) = Ingredient(
        id = id,
        name = name,
        categoryId = categoryId,
        trackingMode = trackingMode,
        baseUnit = baseUnit,
        eachUnitName = eachUnitName,
        usualLocation = Location.PANTRY,
        shelfLifeSource = ShelfLifeSource.CUSTOM,
    )

    private fun source(mealId: Long, amount: Double?, createdAt: Instant = t0) = GroceryMealSource(
        mealId = mealId,
        date = LocalDate.of(2026, 12, 3),
        mealType = MealType.DINNER,
        name = "Meal $mealId",
        amount = amount,
        mealCreatedAt = createdAt,
    )

    private fun auto(
        ingredient: Ingredient,
        amount: Double?,
        sources: List<GroceryMealSource> = listOf(source(1, amount)),
        stapleLevel: Level? = null,
        keepStocked: KeepStockedShortfall? = null,
    ) = GroceryAutoItem(
        ingredient = ingredient,
        amount = amount,
        baseUnit = ingredient.baseUnit,
        displayAmount = amount?.let { GroceryAutoItemBuilder.displayAmount(it, ingredient) },
        shortfall = sources.sumOf { it.amount ?: 0.0 },
        sources = sources,
        stapleLevel = stapleLevel,
        keepStocked = keepStocked,
    )

    private fun staple(ingredient: Ingredient, level: Level, sources: List<GroceryMealSource> = emptyList()) =
        auto(ingredient, amount = null, sources = sources, stapleLevel = level)

    private fun manual(
        id: Long,
        ingredient: Ingredient? = null,
        text: String? = null,
        amount: Double? = null,
        unit: String? = null,
        note: String? = null,
        recipeId: Long? = null,
        createdAt: Instant = at(id),
    ) = GroceryManualItem(
        id = id,
        ingredientId = ingredient?.id,
        text = text,
        amount = amount,
        unit = unit,
        note = note,
        recipeId = recipeId,
        createdAt = createdAt,
    )

    private fun tick(
        id: Long,
        ingredient: Ingredient? = null,
        manualItemId: Long? = null,
        amountBought: Double? = null,
        unit: String? = null,
        tickedAt: Instant = at(100 + id),
    ) = GroceryCartEntry(
        id = id,
        ingredientId = ingredient?.id,
        manualItemId = manualItemId,
        amountBought = amountBought,
        unit = unit,
        tickedAt = tickedAt,
    )

    private fun assemble(
        auto: List<GroceryAutoItem> = emptyList(),
        manual: List<GroceryManualItem> = emptyList(),
        cart: List<GroceryCartEntry> = emptyList(),
        dismissals: List<GroceryDismissal> = emptyList(),
        categories: List<Category> = this.categories,
        ingredients: List<Ingredient> = catalog,
        units: Map<Long, List<IngredientUnit>> = emptyMap(),
        substitutions: List<GrocerySubstitution> = emptyList(),
    ) = GroceryListAssembler.assemble(
        auto = GroceryAutoItems(auto, substitutions),
        manualItems = manual,
        cartEntries = cart,
        dismissals = dismissals,
        categories = categories,
        ingredients = ingredients,
        units = units,
    )

    private val GroceryList.toBuy: List<GroceryListItem> get() = groups.flatMap { it.items }

    private fun GroceryList.row(ingredient: Ingredient): GroceryListItem.IngredientItem? =
        (toBuy + inCart).filterIsInstance<GroceryListItem.IngredientItem>()
            .singleOrNull { it.ingredient.id == ingredient.id }

    private fun List<GroceryAmount>.displays() = map { it.display }

    // ---- Nothing ----

    @Test
    fun `no auto items and no overlays is an empty list`() {
        assemble() shouldBe GroceryList.EMPTY
    }

    // ---- Merging (#26, #33 AC3) ----

    @Test
    fun `an auto item alone keeps its amount and provenance`() {
        val item = auto(chicken, 800.0)
        val row = assemble(auto = listOf(item)).row(chicken).shouldNotBeNull()
        row.auto shouldBe item
        row.manualItems.shouldBeEmpty()
        row.amounts shouldContainExactly listOf(GroceryAmount(800.0, "g", "800 g"))
        row.inCart shouldBe false
        row.bought.shouldBeEmpty()
    }

    @Test
    fun `a manual item for an auto ingredient combines amounts instead of duplicating`() {
        val m = manual(1, chicken, amount = 0.5, unit = "kg", note = "for Sunday", recipeId = 9)
        val list = assemble(auto = listOf(auto(chicken, 800.0)), manual = listOf(m))
        list.toBuy.size shouldBe 1
        val row = list.row(chicken).shouldNotBeNull()
        row.amounts.single().amount shouldBe (1300.0 plusOrMinus 1e-9)
        row.amounts.displays() shouldContainExactly listOf("1.3 kg")
        row.manualItems shouldContainExactly listOf(m)
        row.auto.shouldNotBeNull()
    }

    @Test
    fun `amounts that need conversion stay separate, summed per unit`() {
        val list = assemble(
            auto = listOf(auto(flour, 200.0)),
            manual = listOf(
                manual(1, flour, amount = 1.0, unit = "cups"),
                manual(2, flour, amount = 100.0, unit = "g"),
                manual(3, flour, amount = 1.0, unit = "cup"),
            ),
        )
        val row = list.row(flour).shouldNotBeNull()
        row.amounts.map { it.unit to it.amount } shouldContainExactly listOf("g" to 300.0, "cup" to 2.0)
        row.amounts.displays() shouldContainExactly listOf("300 g", "2 cups")
    }

    @Test
    fun `ingredient units convert manual amounts`() {
        val cup = IngredientUnit(id = 1, ingredientId = flour.id, unit = "cup", factor = 125.0)
        val row = assemble(
            auto = listOf(auto(flour, 200.0)),
            manual = listOf(manual(1, flour, amount = 2.0, unit = "cup")),
            units = mapOf(flour.id to listOf(cup)),
        ).row(flour).shouldNotBeNull()
        row.amounts shouldContainExactly listOf(GroceryAmount(450.0, "g", "450 g"))
    }

    @Test
    fun `manual items without an amount add provenance only`() {
        val m = manual(1, eggs, note = "for brunch")
        val row = assemble(auto = listOf(auto(eggs, 6.0)), manual = listOf(m)).row(eggs).shouldNotBeNull()
        row.amounts shouldContainExactly listOf(GroceryAmount(6.0, "each", "6 eggs"))
        row.manualItems shouldContainExactly listOf(m)
    }

    @Test
    fun `a manual-only ingredient is a row of its own, manual items in the order added`() {
        val later = manual(1, eggs, amount = 2.0, createdAt = at(50))
        val earlier = manual(2, eggs, amount = 4.0, createdAt = at(10))
        val row = assemble(manual = listOf(later, earlier)).row(eggs).shouldNotBeNull()
        row.auto.shouldBeNull()
        row.manualItems shouldContainExactly listOf(earlier, later)
        row.amounts.displays() shouldContainExactly listOf("6 eggs")
    }

    @Test
    fun `a manual item with no amount and no auto item has no amounts`() {
        assemble(manual = listOf(manual(1, chicken))).row(chicken).shouldNotBeNull().amounts.shouldBeEmpty()
    }

    @Test
    fun `plain text items stand alone, one row each`() {
        val towels = manual(1, text = "Paper towels", amount = 2.0)
        val foil = manual(2, text = "Foil")
        val list = assemble(manual = listOf(towels, foil))
        val rows = list.toBuy.map { it.shouldBeInstanceOf<GroceryListItem.TextItem>() }
        rows.map { it.manualItem } shouldContainExactly listOf(foil, towels)
        rows[1].amounts shouldContainExactly listOf(GroceryAmount(2.0, null, "2"))
        rows[0].amounts.shouldBeEmpty()
    }

    @Test
    fun `manual items for an ingredient missing from the catalog are left out`() {
        val ghost = ingredient(99, "Ghost", meat.id)
        assemble(manual = listOf(manual(1, ghost, amount = 1.0))).groups.shouldBeEmpty()
    }

    // ---- Dismissals (#25 AC6) ----

    private fun dismissedAt(ingredient: Ingredient, shortfall: Double, at: Instant = at(30)) =
        GroceryDismissal(ingredientId = ingredient.id, dismissedShortfall = shortfall, dismissedAt = at)

    private fun dismissedAt(ingredient: Ingredient, level: Level, at: Instant = at(30)) =
        GroceryDismissal(ingredientId = ingredient.id, dismissedLevel = level, dismissedAt = at)

    @Test
    fun `a dismissed item stays hidden at the same need`() {
        val list = assemble(auto = listOf(auto(chicken, 800.0)), dismissals = listOf(dismissedAt(chicken, 800.0)))
        list.groups.shouldBeEmpty()
        list.staleDismissals.shouldBeEmpty()
    }

    @Test
    fun `a dismissed item stays hidden when its need shrinks`() {
        val list = assemble(auto = listOf(auto(chicken, 300.0)), dismissals = listOf(dismissedAt(chicken, 800.0)))
        list.groups.shouldBeEmpty()
        list.staleDismissals.shouldBeEmpty()
    }

    @Test
    fun `a dismissed item comes back when its shortfall grows past the dismissed amount`() {
        val list = assemble(auto = listOf(auto(chicken, 900.0)), dismissals = listOf(dismissedAt(chicken, 800.0)))
        list.row(chicken).shouldNotBeNull().auto.shouldNotBeNull()
        list.staleDismissals shouldContainExactly listOf(chicken.id)
    }

    @Test
    fun `a dismissed item comes back when a meal planned after the dismissal needs it, even without an amount`() {
        val item = auto(
            chicken,
            amount = 800.0,
            sources = listOf(source(1, 800.0, createdAt = at(0)), source(2, null, createdAt = at(31))),
        )
        val list = assemble(auto = listOf(item), dismissals = listOf(dismissedAt(chicken, 800.0)))
        list.row(chicken).shouldNotBeNull()
        list.staleDismissals shouldContainExactly listOf(chicken.id)
    }

    @Test
    fun `meals planned before the dismissal don't bring it back`() {
        val item = auto(chicken, amount = 500.0, sources = listOf(source(1, 500.0, createdAt = at(30))))
        assemble(auto = listOf(item), dismissals = listOf(dismissedAt(chicken, 500.0))).groups.shouldBeEmpty()
    }

    @Test
    fun `a dismissed amountless need stays hidden until it gets an amount`() {
        val toTaste = auto(chicken, amount = null, sources = listOf(source(1, null)))
        assemble(auto = listOf(toTaste), dismissals = listOf(dismissedAt(chicken, 0.0))).groups.shouldBeEmpty()
        assemble(auto = listOf(auto(chicken, 50.0)), dismissals = listOf(dismissedAt(chicken, 0.0)))
            .row(chicken).shouldNotBeNull()
    }

    @Test
    fun `a staple dismissed while low stays hidden while low and comes back when out`() {
        val dismissal = dismissedAt(paprika, Level.LOW)
        assemble(auto = listOf(staple(paprika, Level.LOW)), dismissals = listOf(dismissal)).groups.shouldBeEmpty()
        val out = assemble(auto = listOf(staple(paprika, Level.OUT)), dismissals = listOf(dismissal))
        out.row(paprika).shouldNotBeNull().auto.shouldNotBeNull().stapleLevel shouldBe Level.OUT
        out.staleDismissals shouldContainExactly listOf(paprika.id)
    }

    @Test
    fun `a staple dismissed while out stays hidden`() {
        assemble(auto = listOf(staple(paprika, Level.OUT)), dismissals = listOf(dismissedAt(paprika, Level.OUT)))
            .groups.shouldBeEmpty()
    }

    @Test
    fun `a level dismissal doesn't hide a need with an amount`() {
        assemble(auto = listOf(auto(chicken, 100.0)), dismissals = listOf(dismissedAt(chicken, Level.OUT)))
            .row(chicken).shouldNotBeNull()
    }

    @Test
    fun `a shortfall dismissal doesn't hide a staple level`() {
        assemble(auto = listOf(staple(paprika, Level.LOW)), dismissals = listOf(dismissedAt(paprika, 0.0)))
            .row(paprika).shouldNotBeNull()
    }

    @Test
    fun `a keep-stocked top-up that grows comes back`() {
        val item = auto(eggs, 4.0, sources = emptyList(), keepStocked = KeepStockedShortfall(have = 2.0, min = 6.0))
        assemble(auto = listOf(item), dismissals = listOf(dismissedAt(eggs, 4.0))).groups.shouldBeEmpty()
        val grown = auto(eggs, 6.0, sources = emptyList(), keepStocked = KeepStockedShortfall(have = 0.0, min = 6.0))
        assemble(auto = listOf(grown), dismissals = listOf(dismissedAt(eggs, 4.0))).row(eggs).shouldNotBeNull()
    }

    @Test
    fun `a dismissal with no auto item is stale`() {
        val list = assemble(dismissals = listOf(dismissedAt(eggs, 6.0), dismissedAt(chicken, 1.0)))
        list.staleDismissals shouldContainExactly listOf(chicken.id, eggs.id)
    }

    @Test
    fun `manual items still show when the auto item is dismissed`() {
        val m = manual(1, chicken, amount = 200.0, unit = "g")
        val list = assemble(
            auto = listOf(auto(chicken, 800.0)),
            manual = listOf(m),
            dismissals = listOf(dismissedAt(chicken, 800.0)),
        )
        val row = list.row(chicken).shouldNotBeNull()
        row.auto.shouldBeNull()
        row.amounts.displays() shouldContainExactly listOf("200 g")
        list.staleDismissals.shouldBeEmpty()
    }

    // ---- Cart (#27 AC3) ----

    @Test
    fun `ticking an ingredient moves its row to In cart with the amount bought`() {
        val list = assemble(
            auto = listOf(auto(chicken, 800.0), auto(eggs, 6.0)),
            cart = listOf(tick(1, chicken, amountBought = 1.0, unit = "kg")),
        )
        list.toBuy.map { (it as GroceryListItem.IngredientItem).ingredient } shouldContainExactly listOf(eggs)
        val row = list.inCart.single().shouldBeInstanceOf<GroceryListItem.IngredientItem>()
        row.ingredient shouldBe chicken
        row.inCart shouldBe true
        row.amounts.displays() shouldContainExactly listOf("800 g")
        row.bought shouldContainExactly listOf(GroceryAmount(1000.0, "g", "1 kg"))
    }

    @Test
    fun `a tick without an amount has nothing bought`() {
        val row = assemble(auto = listOf(auto(chicken, 800.0)), cart = listOf(tick(1, chicken))).inCart.single()
        row.bought.shouldBeEmpty()
    }

    @Test
    fun `ticking a manual item of an ingredient moves the merged row`() {
        val m = manual(1, chicken, amount = 200.0, unit = "g")
        val list = assemble(
            auto = listOf(auto(chicken, 800.0)),
            manual = listOf(m),
            cart = listOf(tick(1, manualItemId = m.id, amountBought = 2.0, unit = "packs")),
        )
        list.groups.shouldBeEmpty()
        val row = list.inCart.single().shouldBeInstanceOf<GroceryListItem.IngredientItem>()
        row.amounts.displays() shouldContainExactly listOf("1 kg")
        row.bought.map { it.unit to it.amount } shouldContainExactly listOf("pack" to 2.0)
    }

    @Test
    fun `a ticked ingredient with nothing left to buy still shows in the cart`() {
        val row = assemble(cart = listOf(tick(1, eggs, amountBought = 12.0))).inCart.single()
            .shouldBeInstanceOf<GroceryListItem.IngredientItem>()
        row.ingredient shouldBe eggs
        row.auto.shouldBeNull()
        row.amounts.shouldBeEmpty()
        row.bought.displays() shouldContainExactly listOf("12 eggs")
    }

    @Test
    fun `ticking a plain text item moves it to the cart`() {
        val towels = manual(1, text = "Paper towels")
        val list = assemble(manual = listOf(towels), cart = listOf(tick(1, manualItemId = 1, amountBought = 1.0, unit = "Packs")))
        list.groups.shouldBeEmpty()
        val row = list.inCart.single().shouldBeInstanceOf<GroceryListItem.TextItem>()
        row.manualItem shouldBe towels
        row.bought shouldContainExactly listOf(GroceryAmount(1.0, "pack", "1 pack"))
    }

    @Test
    fun `entries for a missing manual item or ingredient are stale`() {
        val ghost = ingredient(99, "Ghost", meat.id)
        val list = assemble(cart = listOf(tick(2, manualItemId = 42), tick(1, ghost)))
        list.inCart.shouldBeEmpty()
        list.staleCartEntryIds shouldContainExactly listOf(1L, 2L)
    }

    @Test
    fun `In cart is in ticking order, then by name`() {
        val towels = manual(1, text = "Paper towels")
        val list = assemble(
            auto = listOf(auto(chicken, 800.0), auto(eggs, 6.0), auto(onion, 2.0)),
            manual = listOf(towels),
            cart = listOf(
                tick(1, eggs, tickedAt = at(300)),
                tick(2, chicken, tickedAt = at(200)),
                tick(3, manualItemId = towels.id, tickedAt = at(300)),
                tick(4, onion, tickedAt = at(100)),
                tick(5, onion, tickedAt = at(400)),
            ),
        )
        list.inCart.map {
            when (it) {
                is GroceryListItem.IngredientItem -> it.ingredient.name
                is GroceryListItem.TextItem -> it.manualItem.text
            }
        } shouldContainExactly listOf("onion", "Chicken thighs", "Eggs", "Paper towels")
        list.inCart.first().cartEntries.map { it.id } shouldContainExactly listOf(4L, 5L)
    }

    // ---- Grouping (#27 AC1) ----

    @Test
    fun `groups follow the given category order, items by name`() {
        val reordered = listOf(dairy, produce, meat, other, spices)
        val list = assemble(
            auto = listOf(auto(chicken, 800.0), auto(eggs, 6.0), auto(onion, 2.0), auto(apple, 3.0)),
            categories = reordered,
        )
        list.groups.map { it.category } shouldContainExactly listOf(dairy, produce, meat)
        list.groups[1].items.map { (it as GroceryListItem.IngredientItem).ingredient } shouldContainExactly
            listOf(apple, onion)
    }

    @Test
    fun `plain text goes under Other, with Other's ingredients`() {
        val misc = ingredient(7, "Batteries", other.id, baseUnit = BaseUnit.EACH)
        val list = assemble(
            manual = listOf(manual(1, text = "Paper towels"), manual(2, misc), manual(3, text = "batteries")),
            ingredients = catalog + misc,
        )
        val group = list.groups.single()
        group.category shouldBe other
        group.items.map { it::class.simpleName to it.amounts.size } shouldContainExactly listOf(
            "IngredientItem" to 0,
            "TextItem" to 0,
            "TextItem" to 0,
        )
        (group.items[1] as GroceryListItem.TextItem).manualItem.text shouldBe "batteries"
    }

    @Test
    fun `unknown categories, and plain text without an Other category, go in a trailing group`() {
        val list = assemble(
            auto = listOf(auto(flour, 100.0), auto(chicken, 100.0)),
            manual = listOf(manual(1, text = "Foil")),
            categories = listOf(meat, produce),
        )
        list.groups.map { it.category } shouldContainExactly listOf(meat, null)
        list.groups[1].items.map { it::class.simpleName } shouldContainExactly listOf("IngredientItem", "TextItem")
    }

    @Test
    fun `substitutions pass through`() {
        val sub = GrocerySubstitution(
            mealId = 1,
            date = LocalDate.of(2026, 12, 3),
            mealType = MealType.DINNER,
            name = "Curry",
            ingredient = chicken,
            substitutes = listOf(eggs),
            shortfall = 100.0,
            boughtOriginal = false,
        )
        assemble(substitutions = listOf(sub)).substitutions shouldContainExactly listOf(sub)
    }

    @Test
    fun `the result doesn't depend on input order`() {
        val autoItems = listOf(auto(chicken, 800.0), auto(eggs, 6.0), staple(paprika, Level.LOW), auto(onion, 1.0))
        val manual = listOf(
            manual(1, chicken, amount = 1.0, unit = "lb"),
            manual(2, text = "Foil"),
            manual(3, flour, amount = 2.0, unit = "cup"),
            manual(4, text = "Paper towels"),
        )
        val cart = listOf(tick(1, eggs), tick(2, manualItemId = 4))
        val dismissals = listOf(dismissedAt(onion, 1.0), dismissedAt(apple, 1.0))
        val expected = assemble(autoItems, manual, cart, dismissals)
        assemble(autoItems.reversed(), manual.reversed(), cart.reversed(), dismissals.reversed()) shouldBe expected
    }
}

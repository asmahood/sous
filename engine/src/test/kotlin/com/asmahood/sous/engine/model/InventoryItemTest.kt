package com.asmahood.sous.engine.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

class InventoryItemTest {

    private val addedAt = Instant.parse("2026-11-30T17:05:00Z")

    private val jsonWithDefaults = Json { encodeDefaults = true }

    private val chicken = InventoryItem(
        id = 7,
        kind = InventoryKind.INGREDIENT,
        ingredientId = 42,
        location = Location.FRIDGE,
        amount = 500.0,
        useBy = LocalDate.of(2026, 12, 2),
        addedAt = addedAt,
    )

    @Test
    fun `json snapshot round-trips every field`() {
        val opened = chicken.copy(
            location = Location.FREEZER,
            useByUserSet = true,
            openedAt = addedAt.plusSeconds(60),
            frozenAt = addedAt.plusSeconds(120),
        )
        val level = InventoryItem(
            kind = InventoryKind.INGREDIENT,
            ingredientId = 3,
            location = Location.PANTRY,
            level = Level.LOW,
            useBy = null,
            addedAt = addedAt,
        )

        for (item in listOf(chicken, opened, level)) {
            Json.decodeFromString<InventoryItem>(Json.encodeToString(item)) shouldBe item
        }
    }

    @Test
    fun `json snapshot format is pinned`() {
        // Snapshots are stored, so property names and value formats are a storage
        // contract: renaming a property breaks undo for existing events.
        val item = chicken.copy(
            location = Location.FREEZER,
            useByUserSet = true,
            openedAt = addedAt.plusSeconds(60),
            frozenAt = addedAt.plusSeconds(120),
        )

        Json.encodeToString(item) shouldBe
            """{"id":7,"kind":"INGREDIENT","ingredientId":42,"location":"FREEZER","amount":500.0,""" +
            """"useBy":"2026-12-02","useByUserSet":true,"addedAt":"2026-11-30T17:05:00Z",""" +
            """"openedAt":"2026-11-30T17:06:00Z","frozenAt":"2026-11-30T17:07:00Z"}"""
        jsonWithDefaults.encodeToString(item.copy(amount = null, level = Level.LOW)) shouldBe
            """{"id":7,"kind":"INGREDIENT","ingredientId":42,"mealId":null,"recipeId":null,"name":null,"location":"FREEZER",""" +
            """"amount":null,"level":"LOW","useBy":"2026-12-02","useByUserSet":true,"addedAt":"2026-11-30T17:05:00Z",""" +
            """"openedAt":"2026-11-30T17:06:00Z","frozenAt":"2026-11-30T17:07:00Z"}"""
    }

    private val leftover = InventoryItem(
        kind = InventoryKind.LEFTOVER,
        mealId = 1,
        name = "Chicken curry",
        location = Location.FRIDGE,
        amount = 2.0,
        useBy = LocalDate.of(2026, 12, 3),
        addedAt = addedAt,
    )

    private val rub = InventoryItem(
        kind = InventoryKind.PREPARED,
        recipeId = 9,
        name = "Smoky BBQ rub",
        location = Location.PANTRY,
        level = Level.FULL,
        useBy = LocalDate.of(2027, 5, 30),
        addedAt = addedAt,
    )

    @Test
    fun `json snapshot keeps a leftover's name`() {
        Json.encodeToString(leftover.copy(mealId = null)) shouldBe
            """{"kind":"LEFTOVER","name":"Chicken curry","location":"FRIDGE","amount":2.0,""" +
            """"useBy":"2026-12-03","addedAt":"2026-11-30T17:05:00Z"}"""
        for (item in listOf(leftover, rub, rub.copy(recipeId = null))) {
            Json.decodeFromString<InventoryItem>(Json.encodeToString(item)) shouldBe item
        }
    }

    @Test
    fun `an ingredient batch needs its ingredient id and no other`() {
        shouldThrow<IllegalArgumentException> { chicken.copy(ingredientId = null) }
        shouldThrow<IllegalArgumentException> { chicken.copy(mealId = 1) }
        shouldThrow<IllegalArgumentException> { chicken.copy(recipeId = 1) }
    }

    @Test
    fun `leftovers and prepared items carry only their own id`() {
        shouldThrow<IllegalArgumentException> { leftover.copy(ingredientId = 42) }
        shouldThrow<IllegalArgumentException> { leftover.copy(recipeId = 9) }
        shouldThrow<IllegalArgumentException> { rub.copy(ingredientId = 42) }
        shouldThrow<IllegalArgumentException> { rub.copy(mealId = 1) }
    }

    @Test
    fun `leftovers and prepared items outlive their meal or recipe`() {
        leftover.copy(mealId = null).name shouldBe "Chicken curry"
        rub.copy(recipeId = null).name shouldBe "Smoky BBQ rub"
    }

    @Test
    fun `leftovers and prepared items need a name, ingredient batches have none`() {
        shouldThrow<IllegalArgumentException> { leftover.copy(name = null) }
        shouldThrow<IllegalArgumentException> { rub.copy(name = " ") }
        shouldThrow<IllegalArgumentException> { chicken.copy(name = "Chicken") }
    }

    @Test
    fun `leftovers are counted in portions and prepared items by level or in servings`() {
        shouldThrow<IllegalArgumentException> { leftover.copy(amount = null, level = Level.LOW) }
        // A batch of a snack or dessert is counted in servings (#368).
        rub.copy(name = "Protein balls", amount = 6.0, level = null).amount shouldBe 6.0
        shouldThrow<IllegalArgumentException> { rub.copy(amount = 1.0) }
        shouldThrow<IllegalArgumentException> { rub.copy(level = null) }
    }

    @Test
    fun `exactly one of amount and level`() {
        shouldThrow<IllegalArgumentException> { chicken.copy(level = Level.FULL) }
        shouldThrow<IllegalArgumentException> { chicken.copy(amount = null) }
        chicken.copy(amount = null, level = Level.OUT).level shouldBe Level.OUT
    }

    @Test
    fun `amount is never negative`() {
        shouldThrow<IllegalArgumentException> { chicken.copy(amount = -1.0) }
        chicken.copy(amount = 0.0).amount shouldBe 0.0
    }
}

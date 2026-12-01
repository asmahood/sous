package com.asmahood.sous.engine.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

class InventoryItemTest {

    private val addedAt = Instant.parse("2026-11-30T17:05:00Z")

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
        Json { encodeDefaults = true }.encodeToString(item.copy(amount = null, level = Level.LOW)) shouldBe
            """{"id":7,"kind":"INGREDIENT","ingredientId":42,"mealId":null,"recipeId":null,"location":"FREEZER",""" +
            """"amount":null,"level":"LOW","useBy":"2026-12-02","useByUserSet":true,"addedAt":"2026-11-30T17:05:00Z",""" +
            """"openedAt":"2026-11-30T17:06:00Z","frozenAt":"2026-11-30T17:07:00Z"}"""
    }

    @Test
    fun `each kind needs its own id and only that id`() {
        shouldThrow<IllegalArgumentException> { chicken.copy(ingredientId = null) }
        shouldThrow<IllegalArgumentException> { chicken.copy(kind = InventoryKind.LEFTOVER) }
        shouldThrow<IllegalArgumentException> { chicken.copy(kind = InventoryKind.PREPARED) }
        shouldThrow<IllegalArgumentException> { chicken.copy(mealId = 1) }
        shouldThrow<IllegalArgumentException> { chicken.copy(kind = InventoryKind.LEFTOVER, mealId = 1, amount = 2.0) }

        val leftover = chicken.copy(kind = InventoryKind.LEFTOVER, ingredientId = null, mealId = 1, amount = 2.0)
        leftover.mealId shouldBe 1
        val rub = chicken.copy(kind = InventoryKind.PREPARED, ingredientId = null, recipeId = 9, amount = null, level = Level.FULL)
        rub.recipeId shouldBe 9
    }

    @Test
    fun `leftovers are counted in portions and prepared items by level`() {
        shouldThrow<IllegalArgumentException> {
            chicken.copy(kind = InventoryKind.LEFTOVER, ingredientId = null, mealId = 1, amount = null, level = Level.LOW)
        }
        shouldThrow<IllegalArgumentException> {
            chicken.copy(kind = InventoryKind.PREPARED, ingredientId = null, recipeId = 9)
        }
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

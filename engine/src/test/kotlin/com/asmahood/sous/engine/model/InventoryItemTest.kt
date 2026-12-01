package com.asmahood.sous.engine.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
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
    fun `json stores enums by name and dates as ISO strings`() {
        val json = Json.encodeToString(chicken)

        json shouldContain "\"kind\":\"INGREDIENT\""
        json shouldContain "\"location\":\"FRIDGE\""
        json shouldContain "\"useBy\":\"2026-12-02\""
        json shouldContain "\"addedAt\":\"2026-11-30T17:05:00Z\""
    }

    @Test
    fun `each kind needs its own id`() {
        shouldThrow<IllegalArgumentException> { chicken.copy(ingredientId = null) }
        shouldThrow<IllegalArgumentException> { chicken.copy(kind = InventoryKind.LEFTOVER) }
        shouldThrow<IllegalArgumentException> { chicken.copy(kind = InventoryKind.PREPARED) }

        chicken.copy(kind = InventoryKind.LEFTOVER, ingredientId = null, mealId = 1, amount = 2.0).mealId shouldBe 1
        chicken.copy(kind = InventoryKind.PREPARED, ingredientId = null, recipeId = 9).recipeId shouldBe 9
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

package com.asmahood.sous.engine.shelflife

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.OpenedEstimate.Opened
import com.asmahood.sous.engine.shelflife.OpenedEstimate.Unaffected
import com.asmahood.sous.engine.shelflife.UseByEstimate.NeverExpires
import com.asmahood.sous.engine.shelflife.UseByEstimate.NotUsuallyStoredHere
import com.asmahood.sous.engine.shelflife.UseByEstimate.UseBy
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ShelfLifeTest {

    private val today = LocalDate.of(2026, 11, 30)

    private fun ingredient(
        name: String,
        pantryDays: Int? = null,
        fridgeDays: Int? = null,
        freezerDays: Int? = null,
        openedDays: Int? = null,
        openedLocation: Location? = null,
        neverExpires: Boolean = false,
    ) = Ingredient(
        name = name,
        categoryId = 1,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.GRAM,
        usualLocation = Location.PANTRY,
        pantryDays = pantryDays,
        fridgeDays = fridgeDays,
        freezerDays = freezerDays,
        openedDays = openedDays,
        openedLocation = openedLocation,
        neverExpires = neverExpires,
        shelfLifeSource = ShelfLifeSource.FOODKEEPER,
    )

    private val chicken = ingredient("Raw chicken", fridgeDays = 2, freezerDays = 270)
    private val tomatoes = ingredient(
        "Canned tomatoes", pantryDays = 540, openedDays = 5, openedLocation = Location.FRIDGE,
    )
    private val salt = ingredient("Salt", pantryDays = 3650, neverExpires = true)

    @Test
    fun `use-by is the added date plus the shelf life at each location`() {
        val butter = ingredient("Butter", pantryDays = 2, fridgeDays = 30, freezerDays = 120)

        ShelfLife.onAdd(butter, Location.PANTRY, today) shouldBe UseBy(LocalDate.of(2026, 12, 2))
        ShelfLife.onAdd(butter, Location.FRIDGE, today) shouldBe UseBy(LocalDate.of(2026, 12, 30))
        ShelfLife.onAdd(butter, Location.FREEZER, today) shouldBe UseBy(LocalDate.of(2027, 3, 30))
    }

    @Test
    fun `a zero-day shelf life is use today`() {
        ShelfLife.onAdd(ingredient("Fish", fridgeDays = 0), Location.FRIDGE, today) shouldBe UseBy(today)
    }

    @Test
    fun `no shelf life at the location warns it isn't usually stored there`() {
        ShelfLife.onAdd(chicken, Location.PANTRY, today) shouldBe NotUsuallyStoredHere(Location.PANTRY)
    }

    @Test
    fun `never-expiring ingredients have no use-by anywhere`() {
        Location.entries.forEach { ShelfLife.onAdd(salt, it, today) shouldBe NeverExpires }
        ShelfLife.onMove(salt, Location.FRIDGE, today) shouldBe NeverExpires
        ShelfLife.onOpen(salt, Location.PANTRY, today) shouldBe Unaffected
    }

    @Test
    fun `moving recalculates from today at the new location`() {
        val moved = LocalDate.of(2026, 12, 1)

        ShelfLife.onMove(chicken, Location.FREEZER, moved) shouldBe UseBy(LocalDate.of(2027, 8, 28))
        ShelfLife.onMove(chicken, Location.FRIDGE, moved) shouldBe UseBy(LocalDate.of(2026, 12, 3))
    }

    @Test
    fun `moving somewhere it isn't usually stored warns`() {
        ShelfLife.onMove(chicken, Location.PANTRY, today) shouldBe NotUsuallyStoredHere(Location.PANTRY)
    }

    @Test
    fun `opening sets use-by to today plus opened days and moves it to the opened location`() {
        ShelfLife.onOpen(tomatoes, Location.PANTRY, today, currentUseBy = LocalDate.of(2028, 5, 1)) shouldBe
            Opened(useBy = LocalDate.of(2026, 12, 5), moveTo = Location.FRIDGE)
    }

    @Test
    fun `opening without a current use-by uses the opened shelf life`() {
        ShelfLife.onOpen(tomatoes, Location.PANTRY, today) shouldBe
            Opened(useBy = LocalDate.of(2026, 12, 5), moveTo = Location.FRIDGE)
    }

    @Test
    fun `opening never makes the use-by later`() {
        val soon = LocalDate.of(2026, 12, 2)

        ShelfLife.onOpen(tomatoes, Location.PANTRY, today, currentUseBy = soon) shouldBe
            Opened(useBy = soon, moveTo = Location.FRIDGE)
    }

    @Test
    fun `opening something already at its opened location doesn't move it`() {
        ShelfLife.onOpen(tomatoes, Location.FRIDGE, today) shouldBe
            Opened(useBy = LocalDate.of(2026, 12, 5), moveTo = null)
    }

    @Test
    fun `opening with no opened location keeps it where it is`() {
        val stock = ingredient("Stock", pantryDays = 365, openedDays = 4)

        ShelfLife.onOpen(stock, Location.PANTRY, today) shouldBe
            Opened(useBy = LocalDate.of(2026, 12, 4), moveTo = null)
    }

    @Test
    fun `opening doesn't affect ingredients without an opened shelf life`() {
        ShelfLife.onOpen(chicken, Location.FRIDGE, today) shouldBe Unaffected
    }
}

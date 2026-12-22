package com.asmahood.sous.engine.stats

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class VarietyStatsTest {

    private val zone = ZoneId.of("America/Toronto")

    private val today = LocalDate.of(2026, 12, 16)

    private fun dish(
        date: LocalDate,
        recipeId: Long? = 1,
        name: String = "Chicken curry",
        role: DishRole = DishRole.MAIN,
        cuisines: Set<String> = setOf("Indian"),
        protein: Protein? = Protein.CHICKEN,
        time: LocalTime = LocalTime.of(18, 30),
    ) = CookedDish(
        cookedAt = date.atTime(time).atZone(zone).toInstant(),
        recipeId = recipeId,
        recipeName = name,
        role = role,
        cuisines = cuisines,
        mainProtein = protein,
    )

    private fun summarize(dishes: List<CookedDish>, today: LocalDate = this.today) =
        VarietyStats.summarize(dishes, today, zone)

    // ---- Windows ----

    @Test
    fun `this month so far is compared with the same days of last month`() {
        val summary = summarize(emptyList())
        summary.current.span shouldBe DateSpan(LocalDate.of(2026, 12, 1), today)
        summary.previous.span shouldBe DateSpan(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 16))
    }

    @Test
    fun `on the last day of a long month the previous window is the whole shorter month`() {
        val summary = summarize(emptyList(), today = LocalDate.of(2027, 3, 31))
        summary.previous.span shouldBe DateSpan(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28))
    }

    @Test
    fun `dishes fall in the month of their local date`() {
        val dishes = listOf(
            // 11:30 pm on 30 November in Toronto is already 1 December in UTC.
            dish(LocalDate.of(2026, 11, 30), recipeId = 1, name = "Late curry", time = LocalTime.of(23, 30)),
            dish(LocalDate.of(2026, 12, 1), recipeId = 2, name = "Early stew", time = LocalTime.of(0, 15)),
        )
        val summary = summarize(dishes)
        summary.current.recipes shouldBe listOf("Early stew")
        summary.previous.recipes.shouldBeEmpty()
    }

    @Test
    fun `dishes outside both windows are ignored`() {
        val dishes = listOf(
            dish(today.plusDays(1), recipeId = 1, name = "Tomorrow"),
            dish(LocalDate.of(2026, 11, 17), recipeId = 2, name = "After the same day last month"),
            dish(LocalDate.of(2026, 10, 31), recipeId = 3, name = "Two months ago"),
            dish(LocalDate.of(2026, 11, 16), recipeId = 4, name = "Same day last month"),
            dish(today, recipeId = 5, name = "Today"),
        )
        val summary = summarize(dishes)
        summary.current.recipes shouldBe listOf("Today")
        summary.previous.recipes shouldBe listOf("Same day last month")
    }

    // ---- Repeats ----

    @Test
    fun `a recipe cooked twice counts once, under its latest name`() {
        val dishes = listOf(
            dish(LocalDate.of(2026, 12, 2), recipeId = 1, name = "Curry"),
            dish(LocalDate.of(2026, 12, 9), recipeId = 1, name = "Chicken curry"),
        )
        val current = summarize(dishes).current
        current.recipeCount shouldBe 1
        current.recipes shouldBe listOf("Chicken curry")
    }

    @Test
    fun `cuisines and proteins shared by recipes count once`() {
        val dishes = listOf(
            dish(LocalDate.of(2026, 12, 2), recipeId = 1, name = "Butter chicken", cuisines = setOf("Indian")),
            dish(LocalDate.of(2026, 12, 3), recipeId = 2, name = "Tikka", cuisines = setOf("indian ", "Mughlai")),
            dish(
                LocalDate.of(2026, 12, 4),
                recipeId = 3,
                name = "Fish tacos",
                cuisines = setOf("Mexican", ""),
                protein = Protein.FISH,
            ),
        )
        val current = summarize(dishes).current
        current.recipes shouldBe listOf("Butter chicken", "Fish tacos", "Tikka")
        current.cuisines shouldBe listOf("Indian", "Mexican", "Mughlai")
        current.proteins shouldBe listOf(Protein.CHICKEN, Protein.FISH)
        current.recipeCount shouldBe 3
        current.cuisineCount shouldBe 3
        current.proteinCount shouldBe 2
    }

    @Test
    fun `no protein set and NONE don't count, vegetables does`() {
        val dishes = listOf(
            dish(LocalDate.of(2026, 12, 2), recipeId = 1, name = "Salad", protein = null),
            dish(LocalDate.of(2026, 12, 3), recipeId = 2, name = "Rice", protein = Protein.NONE),
            dish(LocalDate.of(2026, 12, 4), recipeId = 3, name = "Ratatouille", protein = Protein.VEGETABLES),
        )
        summarize(dishes).current.proteins shouldBe listOf(Protein.VEGETABLES)
    }

    // ---- Deleted recipes ----

    @Test
    fun `a deleted recipe counts by its name but adds no cuisine or protein`() {
        val dishes = listOf(
            dish(LocalDate.of(2026, 12, 2), recipeId = null, name = "Old lasagna", cuisines = setOf("Italian"), protein = Protein.BEEF),
            dish(LocalDate.of(2026, 12, 9), recipeId = null, name = " old Lasagna"),
            dish(LocalDate.of(2026, 12, 10), recipeId = null, name = "Gone soup"),
        )
        val current = summarize(dishes).current
        current.recipes shouldBe listOf("Gone soup", "old Lasagna")
        current.cuisines.shouldBeEmpty()
        current.proteins.shouldBeEmpty()
    }

    @Test
    fun `a deleted recipe is distinct from a live recipe`() {
        val dishes = listOf(
            dish(LocalDate.of(2026, 12, 2), recipeId = null, name = "Curry"),
            dish(LocalDate.of(2026, 12, 3), recipeId = 7, name = "Curry"),
        )
        summarize(dishes).current.recipeCount shouldBe 2
    }

    // ---- Roles ----

    @Test
    fun `sides count but a rub or marinade adds nothing`() {
        val dishes = listOf(
            dish(LocalDate.of(2026, 12, 2), recipeId = 1, name = "Steak", cuisines = setOf("American"), protein = Protein.BEEF),
            dish(
                LocalDate.of(2026, 12, 2),
                recipeId = 2,
                name = "Greek salad",
                role = DishRole.SIDE,
                cuisines = setOf("Greek"),
                protein = Protein.VEGETABLES,
            ),
            dish(
                LocalDate.of(2026, 12, 2),
                recipeId = 3,
                name = "Jerk rub",
                role = DishRole.SEASONING,
                cuisines = setOf("Jamaican"),
                protein = Protein.PORK,
            ),
        )
        val current = summarize(dishes).current
        current.recipes shouldBe listOf("Greek salad", "Steak")
        current.cuisines shouldBe listOf("American", "Greek")
        current.proteins shouldBe listOf(Protein.BEEF, Protein.VEGETABLES)
    }

    @Test
    fun `a snack or dessert adds nothing (#368)`() {
        val day = LocalDate.of(2026, 12, 2)
        val dishes = listOf(
            dish(day, recipeId = 1, name = "Steak", cuisines = setOf("American"), protein = Protein.BEEF),
            dish(day, recipeId = 4, name = "Protein smoothie", role = DishRole.SNACK, cuisines = setOf("Greek"), protein = Protein.EGGS),
            dish(day, recipeId = 5, name = "Tiramisu", role = DishRole.DESSERT, cuisines = setOf("Italian"), protein = null),
        )
        val current = summarize(dishes).current
        current.recipes shouldBe listOf("Steak")
        current.cuisines shouldBe listOf("American")
        current.proteins shouldBe listOf(Protein.BEEF)
    }

    // ---- Empty months ----

    @Test
    fun `no cook history gives empty windows`() {
        val summary = summarize(emptyList())
        listOf(summary.current, summary.previous).forEach { period ->
            period.recipeCount shouldBe 0
            period.cuisineCount shouldBe 0
            period.proteinCount shouldBe 0
            period.recipes.shouldBeEmpty()
        }
    }

    @Test
    fun `an empty previous month beside a busy current one`() {
        val summary = summarize(listOf(dish(LocalDate.of(2026, 12, 5))))
        summary.current.recipeCount shouldBe 1
        summary.current.cuisines shouldBe listOf("Indian")
        summary.previous.recipeCount shouldBe 0
        summary.previous.cuisines.shouldBeEmpty()
        summary.previous.proteins.shouldBeEmpty()
    }
}

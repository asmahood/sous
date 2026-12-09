package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate

class DraftSummaryTest {

    // FIXTURE_TODAY is a Monday. Default settings: use-soon window 2 days, dinner 2, lunch 1.
    private val mon = FIXTURE_TODAY
    private val tue = mon.plusDays(1)
    private val wed = mon.plusDays(2)
    private val thu = mon.plusDays(3)
    private val week = (0L until 4L).map { mon.plusDays(it) }.toSet()

    private fun dinner(
        recipe: Recipe,
        on: LocalDate,
        portions: Int = 2,
        sides: List<Recipe> = emptyList(),
        leftovers: List<LeftoverSlot> = emptyList(),
    ) = ProposedMeal(
        date = on,
        mealType = DINNER,
        portions = portions,
        dishes = listOf(ProposedDish(recipe.id, DishRole.MAIN)) + sides.map { ProposedDish(it.id, DishRole.SIDE) },
        leftovers = leftovers,
    )

    private fun summarize(kitchen: KitchenSnapshot, vararg draft: ProposedMeal, dates: Set<LocalDate> = week) =
        DraftSummarizer.summarize(kitchen, dates, draft.toList())

    private fun DraftSummary.groceryNames() = groceryItems.map { it.name }

    @Test
    fun `an empty draft needs nothing and uses nothing`() {
        val k = kitchen {
            val chicken = ingredient("Chicken")
            stock(chicken, 500.0, useBy = tue)
        }

        val summary = summarize(k)

        summary.groceryItems.shouldBeEmpty()
        summary.useSoonUsed.shouldBeEmpty()
        summary.useSoonStillUsableCount shouldBe 1
    }

    @Nested
    inner class Grocery {

        @Test
        fun `an ingredient short in several sessions counts once`() {
            lateinit var curry: Recipe
            lateinit var soup: Recipe
            val k = kitchen {
                val onion = ingredient("Onion")
                curry = recipe("Curry", servings = 2) { line(onion, 100.0, "g") }
                soup = recipe("Soup", servings = 2) { line(onion, 50.0, "g") }
            }

            val summary = summarize(k, dinner(curry, mon), dinner(soup, wed))

            summary.groceryNames() shouldContainExactly listOf("Onion")
            summary.groceryCount shouldBe 1
        }

        @Test
        fun `stock an earlier session uses isn't there for a later one`() {
            lateinit var curry: Recipe
            val k = kitchen {
                val chicken = ingredient("Chicken")
                stock(chicken, 600.0)
                curry = recipe("Curry", servings = 2) { line(chicken, 600.0, "g") }
            }

            summarize(k, dinner(curry, mon)).groceryItems.shouldBeEmpty()
            summarize(k, dinner(curry, mon), dinner(curry, wed)).groceryNames() shouldContainExactly listOf("Chicken")
        }

        @Test
        fun `grocery items are sorted by name, ignoring case`() {
            lateinit var stew: Recipe
            val k = kitchen {
                val zucchini = ingredient("Zucchini")
                val apple = ingredient("apple")
                val beef = ingredient("Beef")
                stew = recipe("Stew", servings = 2) {
                    line(zucchini, 100.0, "g")
                    line(apple, 100.0, "g")
                    line(beef, 100.0, "g")
                }
            }

            summarize(k, dinner(stew, mon)).groceryNames() shouldContainExactly listOf("apple", "Beef", "Zucchini")
        }

        @Test
        fun `a staple counts only when it's out on the session's day`() {
            lateinit var soup: Recipe
            val k = kitchen {
                val salt = staple("Salt")
                val pepper = staple("Pepper")
                val cumin = staple("Cumin")
                val paprika = staple("Paprika")
                stock(pepper, level = Level.LOW)
                stock(cumin, level = Level.OUT)
                stock(paprika, useBy = tue)
                soup = recipe("Soup", servings = 2) {
                    line(salt)
                    line(pepper, 1.0, "g")
                    line(cumin)
                    line(paprika)
                }
            }

            summarize(k, dinner(soup, mon)).groceryNames() shouldContainExactly listOf("Cumin", "Salt")
            summarize(k, dinner(soup, wed)).groceryNames() shouldContainExactly listOf("Cumin", "Paprika", "Salt")
        }

        @Test
        fun `optional lines never count`() {
            lateinit var soup: Recipe
            val k = kitchen {
                val cream = ingredient("Cream")
                val chives = ingredient("Chives")
                val salt = staple("Salt")
                soup = recipe("Soup", servings = 2) {
                    line(cream, 100.0, "g", optional = true)
                    line(chives, optional = true)
                    line(salt, optional = true)
                }
            }

            summarize(k, dinner(soup, mon)).groceryItems.shouldBeEmpty()
        }

        @Test
        fun `to-taste and unconverted lines count when there's no stock left that day`() {
            lateinit var pasta: Recipe
            val k = kitchen {
                val garlic = ingredient("Garlic")
                val basil = ingredient("Basil")
                val lemon = ingredient("Lemon")
                val parsley = ingredient("Parsley")
                stock(garlic, 50.0)
                stock(lemon, 200.0, useBy = tue)
                pasta = recipe("Pasta", servings = 2) {
                    line(garlic)
                    line(basil)
                    line(lemon, 1.0, "wedge")
                    line(parsley, 2.0, "sprig")
                }
            }

            summarize(k, dinner(pasta, mon)).groceryNames() shouldContainExactly listOf("Basil", "Parsley")
            summarize(k, dinner(pasta, wed)).groceryNames() shouldContainExactly listOf("Basil", "Lemon", "Parsley")
        }

        @Test
        fun `sides' lines count too`() {
            lateinit var steak: Recipe
            lateinit var salad: Recipe
            val k = kitchen {
                val beef = ingredient("Beef")
                val lettuce = ingredient("Lettuce")
                stock(beef, 1000.0)
                steak = recipe("Steak", servings = 2) { line(beef, 300.0, "g") }
                salad = recipe("Salad", servings = 2) { line(lettuce, 100.0, "g") }
            }

            summarize(k, dinner(steak, mon, sides = listOf(salad))).groceryNames() shouldContainExactly listOf("Lettuce")
        }

        @Test
        fun `what meals already on the plan were short of isn't the draft's`() {
            lateinit var stew: Recipe
            lateinit var salad: Recipe
            val k = kitchen {
                val beef = ingredient("Beef")
                val lettuce = ingredient("Lettuce")
                stock(lettuce, 500.0)
                stew = recipe("Stew", servings = 2) { line(beef, 500.0, "g") }
                salad = recipe("Salad", servings = 2) { line(lettuce, 100.0, "g") }
                planned(stew, on = thu)
            }

            summarize(k, dinner(salad, mon)).groceryItems.shouldBeEmpty()
        }

        @Test
        fun `what the draft takes from a meal already on the plan counts`() {
            lateinit var stew: Recipe
            lateinit var burger: Recipe
            val k = kitchen {
                val beef = ingredient("Beef")
                stock(beef, 500.0)
                stew = recipe("Stew", servings = 2) { line(beef, 500.0, "g") }
                burger = recipe("Burger", servings = 2) { line(beef, 500.0, "g") }
                planned(stew, on = thu)
            }

            summarize(k, dinner(burger, mon)).groceryNames() shouldContainExactly listOf("Beef")
        }
    }

    @Nested
    inner class UseSoon {

        @Test
        fun `uses 4 of 5 expiring items`() {
            lateinit var curry: Recipe
            lateinit var salad: Recipe
            val k = kitchen {
                val chicken = ingredient("Chicken")
                val spinach = ingredient("Spinach")
                val cream = ingredient("Cream")
                val lettuce = ingredient("Lettuce")
                val milk = ingredient("Milk")
                stock(chicken, 500.0, useBy = mon)
                stock(spinach, 200.0, useBy = tue)
                stock(cream, 200.0, useBy = tue)
                stock(lettuce, 300.0, useBy = wed)
                stock(milk, 1000.0, useBy = wed)
                curry = recipe("Curry", servings = 2) {
                    line(chicken, 400.0, "g")
                    line(spinach, 100.0, "g")
                    line(cream, 100.0, "g")
                }
                salad = recipe("Salad", servings = 2) { line(lettuce, 100.0, "g") }
            }

            val summary = summarize(k, dinner(curry, mon), dinner(salad, tue))

            summary.useSoonUsedCount shouldBe 4
            summary.useSoonStillUsableCount shouldBe 5
            summary.useSoonUsed.map { it.id } shouldContainExactly listOf(1L, 2L, 3L, 4L)
            summary.useSoonStillUsable.map { it.id } shouldContainExactly listOf(1L, 2L, 3L, 4L, 5L)
        }

        @Test
        fun `only in-stock use-soon ingredient batches with a use-by in the planned days count`() {
            val k = kitchen {
                val chicken = ingredient("Chicken")
                val salt = staple("Salt")
                stock(chicken, 100.0, useBy = tue) // 1: counts
                stock(chicken, 100.0, useBy = wed) // 2: use soon, after the planned days
                stock(chicken, 100.0, useBy = thu) // 3: not use soon yet
                stock(chicken, 100.0, useBy = mon.minusDays(1)) // 4: expired
                stock(chicken, 0.0, useBy = tue) // 5: none left
                stock(salt, level = Level.OUT, useBy = tue) // 6: out
                stock(salt, level = Level.LOW, useBy = tue) // 7: counts
                leftover("Stew", 2.0, useBy = tue) // 8: a leftover
            }

            summarize(k, dates = setOf(mon, tue)).useSoonStillUsable.map { it.id } shouldContainExactly listOf(1L, 7L)
            summarize(k, dates = emptySet()).useSoonStillUsable.shouldBeEmpty()
        }

        @Test
        fun `batches meals on the plan reserve in full aren't the draft's to use`() {
            lateinit var curry: Recipe
            val k = kitchen {
                val chicken = ingredient("Chicken")
                stock(chicken, 400.0, useBy = tue) // 1: all reserved
                stock(chicken, 400.0, useBy = tue) // 2: half reserved
                curry = recipe("Curry", servings = 2) { line(chicken, 600.0, "g") }
                planned(curry, on = mon)
            }

            val summary = summarize(k, dinner(curry, tue, portions = 1))

            summary.useSoonStillUsable.map { it.id } shouldContainExactly listOf(2L)
            summary.useSoonUsed.map { it.id } shouldContainExactly listOf(2L)
        }

        @Test
        fun `a batch past its use-by on the session's day isn't used`() {
            lateinit var curry: Recipe
            val k = kitchen {
                val chicken = ingredient("Chicken")
                stock(chicken, 400.0, useBy = tue)
                curry = recipe("Curry", servings = 2) { line(chicken, 200.0, "g") }
            }

            val summary = summarize(k, dinner(curry, wed))

            summary.useSoonUsed.shouldBeEmpty()
            summary.useSoonStillUsableCount shouldBe 1
            summary.groceryNames() shouldContainExactly listOf("Chicken")
        }

        @Test
        fun `staple and to-taste lines use what's still good and unreserved that day`() {
            lateinit var soup: Recipe
            lateinit var stew: Recipe
            val k = kitchen {
                val parsley = staple("Parsley")
                val garlic = ingredient("Garlic")
                stock(parsley, level = Level.FULL, useBy = tue) // 1
                stock(garlic, 50.0, useBy = mon) // 2
                stock(garlic, 50.0, useBy = tue) // 3
                soup = recipe("Soup", servings = 2) {
                    line(parsley)
                    line(garlic)
                }
                stew = recipe("Stew", servings = 2) { line(garlic, 50.0, "g") }
            }

            summarize(k, dinner(soup, mon)).useSoonUsed.map { it.id } shouldContainExactly listOf(2L, 1L, 3L)
            summarize(k, dinner(soup, tue)).useSoonUsed.map { it.id } shouldContainExactly listOf(1L, 3L)
            // The stew on Monday takes all of batch 2; the soup on Tuesday still finds batch 3.
            summarize(k, dinner(stew, mon), dinner(soup, tue)).useSoonUsed.map { it.id } shouldContainExactly
                listOf(2L, 1L, 3L)
            // Two stews take both batches; nothing is left for Tuesday's soup to use.
            summarize(k, dinner(stew, mon, portions = 4), dinner(soup, tue)).let {
                it.useSoonUsed.map { item -> item.id } shouldContainExactly listOf(2L, 1L, 3L)
                it.groceryNames() shouldContainExactly listOf("Garlic")
            }
        }
    }

    @Nested
    inner class FromProposal {

        @Test
        fun `summarizes the proposed and fixed picks, skipping kept sessions`() {
            lateinit var curry: Recipe
            lateinit var salad: Recipe
            val k = kitchen {
                val chicken = ingredient("Chicken")
                val lettuce = ingredient("Lettuce")
                val beef = ingredient("Beef")
                stock(chicken, 1000.0, useBy = tue)
                curry = recipe("Curry", servings = 2) { line(chicken, 300.0, "g") }
                salad = recipe("Salad", servings = 2) { line(lettuce, 100.0, "g") }
                val stew = recipe("Stew", type = RecipeType.SIDE, servings = 2) {
                    line(beef, 100.0, "g")
                }
                planned(stew, on = thu)
            }
            val request = WeekPlanRequest(
                dates = week,
                cookDinners = setOf(mon, wed, thu),
                fixed = listOf(FixedSession(wed, salad.id, portions = 2, leftovers = emptyList())),
            )
            val proposal = WeekPlanner.propose(k, request)
            proposal.sessions.map { it.status } shouldContainExactly
                listOf(SessionStatus.PROPOSED, SessionStatus.FIXED, SessionStatus.KEPT)
            val monday = proposal.sessions[0].pick!!

            val summary = DraftSummarizer.summarize(k, week, proposal)

            summary shouldBe summarize(
                k,
                dinner(monday.recipe, mon, portions = monday.portions, leftovers = monday.leftovers.slots),
                dinner(salad, wed),
            )
            summary.groceryNames() shouldContainExactly listOf("Lettuce")
            summary.useSoonUsedCount shouldBe 1
        }

        @Test
        fun `sessions with no candidate add nothing`() {
            val k = kitchen { recipe("Rice", type = RecipeType.SIDE) }
            val proposal = WeekPlanner.propose(k, WeekPlanRequest(week, setOf(mon)))
            proposal.sessions.single().status shouldBe SessionStatus.NO_CANDIDATE

            DraftSummarizer.summarize(k, week, proposal) shouldBe DraftSummary(emptyList(), emptyList(), emptyList())
        }
    }

    @Test
    fun `the same inputs give the same summary, whatever the draft's order`() {
        lateinit var curry: Recipe
        lateinit var salad: Recipe
        val k = kitchen {
            val chicken = ingredient("Chicken")
            val lettuce = ingredient("Lettuce")
            stock(chicken, 300.0, useBy = tue)
            stock(lettuce, 100.0, useBy = wed)
            curry = recipe("Curry", servings = 2) { line(chicken, 300.0, "g") }
            salad = recipe("Salad", servings = 2) { line(lettuce, 200.0, "g") }
        }
        val first = summarize(k, dinner(curry, mon), dinner(salad, tue, leftovers = listOf(LeftoverSlot(wed, LUNCH, 1))))
        val again = summarize(k, dinner(salad, tue, leftovers = listOf(LeftoverSlot(wed, LUNCH, 1))), dinner(curry, mon))

        again shouldBe first
        first.groceryNames() shouldContainExactly listOf("Lettuce")
        first.useSoonUsedCount shouldBe 2
    }
}

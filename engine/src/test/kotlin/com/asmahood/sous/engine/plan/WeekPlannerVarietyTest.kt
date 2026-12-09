package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.plan.ClashKind.CUISINE
import com.asmahood.sous.engine.plan.ClashKind.PROTEIN
import com.asmahood.sous.engine.plan.ClashKind.RECIPE
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** [WeekPlanner]'s variety rule, alternatives and Regenerate (#37 AC5, AC6). */
class WeekPlannerVarietyTest {

    // FIXTURE_TODAY is a Monday.
    private val mon = FIXTURE_TODAY
    private val tue = mon.plusDays(1)
    private val wed = mon.plusDays(2)
    private val thu = mon.plusDays(3)
    private val week = (0 until 7).map { mon.plusDays(it.toLong()) }.toSet()

    private fun propose(
        kitchen: KitchenSnapshot,
        cookDinners: Set<LocalDate>,
        fixed: List<FixedSession> = emptyList(),
        avoid: Set<Long> = emptySet(),
    ) = WeekPlanner.propose(kitchen, WeekPlanRequest(week, cookDinners, fixed, avoid))

    private fun WeekProposal.on(date: LocalDate) = sessions.single { it.date == date }

    private fun WeekProposal.pickOn(date: LocalDate) = on(date).pick!!.recipe.name

    private fun List<SessionCandidate>.names() = map { it.recipe.name }

    /** A main that needs an ingredient there's none of: never Ready. */
    private fun KitchenBuilder.needsShopping(name: String, protein: Protein? = null, cuisines: List<Cuisine> = emptyList()) {
        val saffron = ingredient("Saffron for $name")
        recipe(name, protein = protein, cuisines = cuisines) { line(saffron, 1.0, "g") }
    }

    @Nested
    inner class VarietyRule {

        @Test
        fun `a cuisine isn't repeated on the next cook day, even by a Ready main`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                recipe("A pasta", cuisines = listOf(italian))
                recipe("B pizza", cuisines = listOf(italian))
                needsShopping("C curry", cuisines = listOf(cuisine("Indian")))
            }
            val proposal = propose(k, setOf(mon, wed))

            proposal.pickOn(mon) shouldBe "A pasta"
            val wednesday = proposal.on(wed)
            wednesday.pick!!.recipe.name shouldBe "C curry"
            wednesday.pick!!.scored.match.bucket shouldBe Bucket.ALMOST
            wednesday.clashes.shouldBeEmpty()
            wednesday.candidates.single { it.recipe.name == "B pizza" }.clashes shouldContainExactly
                listOf(VarietyClash(CUISINE, mon))
        }

        @Test
        fun `a main protein set on the recipe isn't repeated`() {
            val k = kitchen {
                recipe("A roast chicken", protein = Protein.CHICKEN)
                recipe("B chicken pie", protein = Protein.CHICKEN)
                needsShopping("C steak", protein = Protein.BEEF)
            }
            val proposal = propose(k, setOf(mon, wed))

            proposal.pickOn(mon) shouldBe "A roast chicken"
            proposal.pickOn(wed) shouldBe "C steak"
        }

        @Test
        fun `a main protein suggested from the lines isn't repeated`() {
            val k = kitchen {
                val chicken = ingredient("Chicken", protein = Protein.CHICKEN)
                stock(chicken, 10_000.0)
                recipe("A roast chicken") { line(chicken, 500.0, "g") }
                recipe("B chicken pie") { line(chicken, 500.0, "g") }
                needsShopping("C dal")
            }
            val proposal = propose(k, setOf(mon, wed))

            proposal.pickOn(mon) shouldBe "A roast chicken"
            proposal.pickOn(wed) shouldBe "C dal"
            proposal.on(wed).candidates.single { it.recipe.name == "B chicken pie" }.clashes shouldContainExactly
                listOf(VarietyClash(PROTEIN, mon))
        }

        @Test
        fun `no main protein and vegetables never repeat`() {
            val k = kitchen {
                recipe("A salad", protein = Protein.VEGETABLES)
                recipe("B ratatouille", protein = Protein.VEGETABLES)
                recipe("C broth", protein = Protein.NONE)
                needsShopping("D steak", protein = Protein.BEEF)
            }
            val proposal = propose(k, setOf(mon, wed, thu.plusDays(1)))

            proposal.pickOn(mon) shouldBe "A salad"
            proposal.on(wed).clashes.shouldBeEmpty()
            proposal.on(wed).pick!!.scored.match.bucket shouldBe Bucket.READY
            proposal.on(wed).candidates.single { it.recipe.name == "B ratatouille" }.clashes.shouldBeEmpty()
            proposal.on(thu.plusDays(1)).pick!!.scored.match.bucket shouldBe Bucket.READY
        }

        @Test
        fun `the same recipe isn't cooked on consecutive cook days`() {
            val k = kitchen {
                recipe("A stew")
                needsShopping("B curry")
            }
            val proposal = propose(k, setOf(mon, wed))

            proposal.pickOn(mon) shouldBe "A stew"
            proposal.pickOn(wed) shouldBe "B curry"
        }

        @Test
        fun `when nothing fits the best main is used and the clash reported against the previous cook day`() {
            val k = kitchen { recipe("A stew") }
            val proposal = propose(k, setOf(mon, thu))

            val thursday = proposal.on(thu)
            thursday.status shouldBe SessionStatus.PROPOSED
            thursday.pick!!.recipe.name shouldBe "A stew"
            thursday.clashes shouldContainExactly listOf(VarietyClash(RECIPE, mon))
        }

        @Test
        fun `clashes are listed by kind`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                recipe("A lasagne", protein = Protein.BEEF, cuisines = listOf(italian))
            }
            val proposal = propose(k, setOf(mon, wed))

            proposal.on(wed).clashes shouldContainExactly
                listOf(VarietyClash(CUISINE, mon), VarietyClash(PROTEIN, mon), VarietyClash(RECIPE, mon))
        }

        @Test
        fun `a meal already planned on an earlier day is the previous cook day`() {
            val k = kitchen {
                val stew = recipe("A stew")
                needsShopping("B curry")
                planned(stew, on = tue)
            }
            val proposal = propose(k, setOf(wed))

            proposal.pickOn(wed) shouldBe "B curry"
        }

        @Test
        fun `a kept session is a neighbour`() {
            val k = kitchen {
                val stew = recipe("A stew")
                needsShopping("B curry")
                planned(stew, on = mon)
            }
            val proposal = propose(k, setOf(mon, wed))

            proposal.on(mon).status shouldBe SessionStatus.KEPT
            proposal.pickOn(wed) shouldBe "B curry"
        }

        @Test
        fun `a meal already planned on a later day is a neighbour too`() {
            val k = kitchen {
                val stew = recipe("A stew")
                needsShopping("B curry")
                planned(stew, on = thu)
            }
            val proposal = propose(k, setOf(mon))

            proposal.pickOn(mon) shouldBe "B curry"
            proposal.on(mon).candidates.single { it.recipe.name == "A stew" }.clashes shouldContainExactly
                listOf(VarietyClash(RECIPE, thu))
        }

        @Test
        fun `only the nearest cook day on each side counts`() {
            val k = kitchen {
                val stew = recipe("A stew")
                val curry = recipe("B curry")
                planned(stew, on = mon)
                planned(curry, on = tue)
            }
            val proposal = propose(k, setOf(thu))

            proposal.pickOn(thu) shouldBe "A stew"
            proposal.on(thu).clashes.shouldBeEmpty()
        }

        @Test
        fun `a later fixed session is a neighbour, and a fixed session reports its own clashes`() {
            val k = kitchen {
                recipe("A stew")
                needsShopping("B curry")
            }
            val stew = k.recipes.first()
            val proposal = propose(
                k,
                setOf(mon, wed, thu.plusDays(1)),
                fixed = listOf(FixedSession(wed, stew.id, 2, emptyList()), FixedSession(thu.plusDays(1), stew.id, 2, emptyList())),
            )

            proposal.pickOn(mon) shouldBe "B curry"
            proposal.on(wed).status shouldBe SessionStatus.FIXED
            proposal.on(wed).clashes shouldContainExactly listOf(VarietyClash(RECIPE, thu.plusDays(1)))
            proposal.on(thu.plusDays(1)).clashes shouldContainExactly listOf(VarietyClash(RECIPE, wed))
        }

        @Test
        fun `a neighbouring meal's sides don't count`() {
            val k = kitchen {
                val indian = cuisine("Indian")
                val rice = recipe("Rice", type = RecipeType.SIDE, cuisines = listOf(indian))
                val pasta = recipe("A pasta", cuisines = listOf(cuisine("Italian")))
                recipe("B curry", cuisines = listOf(indian))
                planned(pasta, on = mon, sides = listOf(rice))
            }
            val proposal = propose(k, setOf(wed))

            proposal.pickOn(wed) shouldBe "B curry"
            proposal.on(wed).clashes.shouldBeEmpty()
        }

        @Test
        fun `the same inputs give the same proposal`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                recipe("A pasta", protein = Protein.PORK, cuisines = listOf(italian))
                recipe("B pizza", cuisines = listOf(italian))
                recipe("C curry", protein = Protein.CHICKEN)
                recipe("D stew", protein = Protein.CHICKEN)
            }
            val cook = setOf(mon, tue, thu, thu.plusDays(2))

            propose(k, cook, avoid = setOf(1)) shouldBe propose(k, cook, avoid = setOf(1))
        }
    }

    @Nested
    inner class Alternatives {

        @Test
        fun `a session offers the next best, at most five`() {
            val k = kitchen { listOf("A", "B", "C", "D", "E", "F", "G").forEach { recipe(it) } }
            val session = propose(k, setOf(mon)).on(mon)

            session.candidates.names() shouldContainExactly listOf("A", "B", "C", "D", "E", "F", "G")
            session.alternatives.names() shouldContainExactly listOf("B", "C", "D", "E", "F")
            WeekPlanner.MAX_ALTERNATIVES shouldBe 5
        }

        @Test
        fun `alternatives fit the variety rule with both neighbours as finally proposed`() {
            val k = kitchen {
                val indian = cuisine("Indian")
                recipe("A stew")
                recipe("B curry", cuisines = listOf(indian))
                recipe("C dal", cuisines = listOf(indian))
                recipe("D tacos", cuisines = listOf(cuisine("Mexican")))
            }
            val proposal = propose(k, setOf(mon, wed))

            proposal.pickOn(mon) shouldBe "A stew"
            proposal.pickOn(wed) shouldBe "B curry"
            // B is Wednesday's pick and C shares its cuisine.
            proposal.on(mon).alternatives.names() shouldContainExactly listOf("D tacos")
            proposal.on(mon).alternatives.single().clashes.shouldBeEmpty()
            // A is Monday's pick.
            proposal.on(wed).alternatives.names() shouldContainExactly listOf("C dal", "D tacos")
        }

        @Test
        fun `when the pick clashes the alternatives are listed with their clashes`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                recipe("A pasta", cuisines = listOf(italian))
                recipe("B pizza", cuisines = listOf(italian))
            }
            val wednesday = propose(k, setOf(mon, wed)).on(wed)

            wednesday.pick!!.recipe.name shouldBe "A pasta"
            wednesday.clashes shouldContainExactly listOf(VarietyClash(CUISINE, mon), VarietyClash(RECIPE, mon))
            wednesday.alternatives.names() shouldContainExactly listOf("B pizza")
            wednesday.alternatives.single().clashes shouldContainExactly listOf(VarietyClash(CUISINE, mon))
        }

        @Test
        fun `fixed, kept and empty sessions offer none`() {
            val k = kitchen {
                val stew = recipe("A stew")
                recipe("B curry")
                planned(stew, on = tue)
            }
            val fixed = FixedSession(mon, k.recipes.first().id, 2, emptyList())
            val proposal = propose(k, setOf(mon, tue), fixed = listOf(fixed))

            proposal.on(mon).alternatives.shouldBeEmpty()
            proposal.on(tue).alternatives.shouldBeEmpty()
            val none = propose(kitchen { recipe("Rice", type = RecipeType.SIDE) }, setOf(mon)).on(mon)
            none.status shouldBe SessionStatus.NO_CANDIDATE
            none.alternatives.shouldBeEmpty()
        }
    }

    @Nested
    inner class Clashes {

        @Test
        fun `a main is checked against the cook days either side on the plan, not its own day`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                val pasta = recipe("Pasta", cuisines = listOf(italian), protein = Protein.CHICKEN)
                val roast = recipe("Roast chicken", protein = Protein.CHICKEN)
                recipe("Pizza", cuisines = listOf(italian))
                recipe("Fish", protein = Protein.FISH)
                planned(pasta, on = mon)
                planned(roast, on = tue)
                planned(pasta, on = thu)
            }
            val (pasta, roast, pizza, fish) = k.recipes

            WeekPlanner.clashes(k, wed, pasta) shouldContainExactly listOf(
                VarietyClash(PROTEIN, tue),
                VarietyClash(CUISINE, thu),
                VarietyClash(PROTEIN, thu),
                VarietyClash(RECIPE, thu),
            )
            WeekPlanner.clashes(k, tue, pizza) shouldContainExactly
                listOf(VarietyClash(CUISINE, mon), VarietyClash(CUISINE, thu))
            WeekPlanner.clashes(k, tue, roast) shouldContainExactly
                listOf(VarietyClash(PROTEIN, mon), VarietyClash(PROTEIN, thu))
            WeekPlanner.clashes(k, wed, fish).shouldBeEmpty()
        }
    }

    @Nested
    inner class Regenerate {

        private val fourMains = kitchen { listOf("A", "B", "C", "D").forEach { recipe(it) } }

        private fun regenerate(
            kitchen: KitchenSnapshot,
            request: WeekPlanRequest,
            proposal: WeekProposal,
            locked: Set<LocalDate>,
        ): Pair<WeekPlanRequest, WeekProposal> {
            val next = request.regenerating(proposal, locked)
            return next to WeekPlanner.propose(kitchen, next)
        }

        @Test
        fun `locked sessions are kept and the others get recipes not proposed before`() {
            val request = WeekPlanRequest(week, setOf(mon, wed))
            val first = WeekPlanner.propose(fourMains, request)
            first.pickOn(mon) shouldBe "A"
            first.pickOn(wed) shouldBe "B"

            val (next, second) = regenerate(fourMains, request, first, locked = setOf(mon))

            next.fixed shouldContainExactly listOf(first.on(mon).pick!!.toFixed(mon))
            next.avoid shouldBe setOf(first.on(wed).pick!!.recipe.id)
            second.on(mon).status shouldBe SessionStatus.FIXED
            second.on(mon).pick!!.recipe.name shouldBe "A"
            second.on(mon).pick!!.portions shouldBe first.on(mon).pick!!.portions
            second.on(mon).pick!!.leftovers shouldBe first.on(mon).pick!!.leftovers
            second.pickOn(wed) shouldBe "C"
        }

        @Test
        fun `avoided recipes build up and are used again once nothing else fits`() {
            var request = WeekPlanRequest(week, setOf(mon, wed))
            var proposal = WeekPlanner.propose(fourMains, request)
            val picks = mutableListOf(proposal.pickOn(wed))
            repeat(3) {
                val (next, regenerated) = regenerate(fourMains, request, proposal, locked = setOf(mon))
                request = next
                proposal = regenerated
                picks += proposal.pickOn(wed)
            }

            // A is Monday's, so it would repeat: B, C and D are tried, then B again.
            picks shouldContainExactly listOf("B", "C", "D", "B")
            request.avoid shouldBe fourMains.recipes.filter { it.name != "A" }.map { it.id }.toSet()
        }

        @Test
        fun `with nothing locked every session gets something new`() {
            val request = WeekPlanRequest(week, setOf(mon, wed))
            val first = WeekPlanner.propose(fourMains, request)

            val (_, second) = regenerate(fourMains, request, first, locked = emptySet())

            second.pickOn(mon) shouldBe "C"
            second.pickOn(wed) shouldBe "D"
        }

        @Test
        fun `meals on the plan and fixed sessions are kept`() {
            val k = kitchen {
                val stew = recipe("A stew")
                listOf("B", "C", "D", "E").forEach { recipe(it) }
                planned(stew, on = tue)
            }
            val fixed = FixedSession(thu, k.recipes.last().id, 2, emptyList())
            val request = WeekPlanRequest(week, setOf(mon, tue, wed, thu), listOf(fixed))
            val first = WeekPlanner.propose(k, request)

            val (next, second) = regenerate(k, request, first, locked = setOf(tue))

            next.fixed shouldContainExactly listOf(fixed)
            second.on(tue).status shouldBe SessionStatus.KEPT
            second.on(thu).status shouldBe SessionStatus.FIXED
            second.on(thu).pick!!.recipe.name shouldBe "E"
            (second.pickOn(mon) == first.pickOn(mon)) shouldBe false
            (second.pickOn(wed) == first.pickOn(wed)) shouldBe false
        }
    }
}

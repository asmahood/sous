package com.asmahood.sous.ui.bulkadd

import com.asmahood.sous.testing.SousJUnitRunner
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class StarterStaplesTest {

    /** The seed's ingredient keys, from seed/ingredients.csv at the repo root. */
    private val seedKeys: Set<String> by lazy {
        val csv = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "seed/ingredients.csv") }
            .first { it.isFile }
        csv.readLines().drop(1).filter { it.isNotBlank() }.map { it.substringBefore(',') }.toSet()
    }

    @Test
    fun `every starter staple is in the seed`() {
        val missing = STARTER_STAPLE_SEED_KEYS.filter { it !in seedKeys }
        assertTrue("not in seed/ingredients.csv: $missing", missing.isEmpty())
    }

    @Test
    fun `starter staples are listed once each`() {
        assertEquals(STARTER_STAPLE_SEED_KEYS.distinct(), STARTER_STAPLE_SEED_KEYS)
    }
}

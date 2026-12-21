package com.asmahood.sous.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.asmahood.sous.ai.gemini.DelayingGeminiClient
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Debug builds only: sends one AI request through the router and shows the parsed drafts in
 * logcat (tag AiDebug) and a toast, for device checks before any feature uses AI. Run it with Sous
 * in the foreground (the on-device model refuses background use):
 * ```
 * adb shell am broadcast -n <package>/com.asmahood.sous.ai.AiDebugReceiver \
 *   --es missing buttermilk --es recipe Pancakes --es stock "milk,lemon,plain yogurt,white vinegar"
 * ```
 * `--ez rubs true` asks for rubs instead (`--es protein chicken`, `--es stock` for the spices).
 *
 * `--ei gemini_delay 75` sends nothing: it holds Gemini's next request for 75 seconds (once), so an
 * AI sheet shows its slow wait text and, past the attempt timeout, the retry (#349).
 */
@AndroidEntryPoint
class AiDebugReceiver : BroadcastReceiver() {

    @Inject
    lateinit var router: AiRouter

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    @Inject
    lateinit var gemini: DelayingGeminiClient

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.hasExtra(GEMINI_DELAY)) {
            gemini.nextDelay = intent.getIntExtra(GEMINI_DELAY, 0).coerceAtLeast(0).seconds
            Log.i(TAG, "Gemini's next request waits ${gemini.nextDelay} first")
            return
        }
        val stock = intent.getStringExtra("stock").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val rubs = intent.getBooleanExtra("rubs", false)
        // Not goAsync: a rubs answer can take longer than its limit. Sous is in the foreground, so
        // the process stays alive.
        scope.launch {
            val started = System.currentTimeMillis()
            val lines: List<String> = if (rubs) {
                val request = RubRequest(
                    protein = intent.getStringExtra("protein")?.let { name ->
                        Protein.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                    },
                    baseCuisine = null,
                    chosenCuisine = intent.getStringExtra("cuisine"),
                    inStock = stock,
                    avoidNames = emptyList(),
                )
                describe(router.suggestRubs(request)) { "${it.name} (${it.type}): ${it.ingredientLines.joinToString("; ")}" }
            } else {
                val request = SubstituteRequest(
                    missing = IngredientAmount(intent.getStringExtra("missing") ?: "buttermilk", 250.0, "ml"),
                    recipeName = intent.getStringExtra("recipe") ?: "Pancakes",
                    dishRole = DishRole.MAIN,
                    inStock = stock,
                )
                describe(router.suggestSubstitutes(request)) { draft ->
                    val parts = draft.parts.joinToString(" + ") { "${it.amount} ${it.unit.orEmpty()} ${it.ingredientName}" }
                    "$parts for ${draft.forAmount ?: 1} ${draft.forUnit.orEmpty()}: ${draft.note}"
                }
            }
            val elapsed = System.currentTimeMillis() - started
            lines.forEach { Log.i(TAG, it) }
            Log.i(TAG, "Took $elapsed ms")
            withContext(Dispatchers.Main) {
                Toast.makeText(app, lines.joinToString("\n"), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun <T> describe(result: AiResult<List<T>>, line: (T) -> String): List<String> = when (result) {
        is AiResult.Success -> listOf("${result.value.size} draft(s)") + result.value.map(line)
        is AiResult.Failed -> listOf("Failed: ${result.failure}")
        is AiResult.Unavailable -> listOf("Unavailable: ${result.availability}")
    }

    private companion object {
        const val TAG = "AiDebug"
        const val GEMINI_DELAY = "gemini_delay"
    }
}

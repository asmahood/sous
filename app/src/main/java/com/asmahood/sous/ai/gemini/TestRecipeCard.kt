package com.asmahood.sous.ai.gemini

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream

/** Debug builds' Test Gemini: a recipe card drawn by Sous, so the photo test sends no real photo. */
internal object TestRecipeCard {

    private val LINES = listOf(
        "Buttermilk Pancakes" to true,
        "Serves 4 · 20 minutes" to false,
        "" to false,
        "2 cups flour" to false,
        "2 tbsp sugar" to false,
        "2 tsp baking powder" to false,
        "2 cups buttermilk" to false,
        "2 eggs" to false,
        "" to false,
        "1. Whisk the dry ingredients." to false,
        "2. Stir in buttermilk and eggs." to false,
        "3. Cook on a hot griddle." to false,
    )

    fun jpeg(): ByteArray {
        val bitmap = createBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = TEXT_SIZE
        }
        val title = Paint(body).apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = TITLE_SIZE
        }
        var y = MARGIN + TITLE_SIZE
        LINES.forEach { (text, isTitle) ->
            canvas.drawText(text, MARGIN, y, if (isTitle) title else body)
            y += LINE_HEIGHT
        }
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    private const val WIDTH = 800
    private const val HEIGHT = 900
    private const val MARGIN = 48f
    private const val TEXT_SIZE = 34f
    private const val TITLE_SIZE = 48f
    private const val LINE_HEIGHT = 60f
    private const val QUALITY = 85
}

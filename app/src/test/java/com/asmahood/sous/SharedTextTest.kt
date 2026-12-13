package com.asmahood.sous

import android.content.Intent
import com.asmahood.sous.testing.SousTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
class SharedTextTest {

    private fun share(text: String?, type: String = "text/plain", action: String = Intent.ACTION_SEND) =
        Intent(action).setType(type).apply { if (text != null) putExtra(Intent.EXTRA_TEXT, text) }

    @Test
    fun `a page shared from Chrome gives its title and link`() {
        assertEquals("Tomato soup\nhttps://example.com/soup", share("  Tomato soup\nhttps://example.com/soup \n").sharedText())
    }

    @Test
    fun `plain text with a charset is still a share`() {
        assertEquals("https://example.com", share("https://example.com", type = "text/plain; charset=utf-8").sharedText())
    }

    @Test
    fun `blank or missing text is not a share`() {
        assertNull(share("   ").sharedText())
        assertNull(share(null).sharedText())
    }

    @Test
    fun `another action or type is not a share`() {
        assertNull(share("https://example.com", action = Intent.ACTION_VIEW).sharedText())
        assertNull(share("https://example.com", type = "image/jpeg").sharedText())
        assertNull(Intent(Intent.ACTION_MAIN).sharedText())
    }
}

package com.asmahood.sous.ai.gemini

import com.asmahood.sous.ai.chatgpt.JvmCipher
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
class GeminiStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the setup round trips, sealed on disk`() {
        val dir = folder.newFolder("gemini")
        val store = GeminiStore(dir, JvmCipher())
        store.write(GeminiSetup(TEST_CONFIG, accepted = true))

        assertEquals(GeminiSetup(TEST_CONFIG, accepted = true), store.read())
        dir.listFiles()!!.forEach { file ->
            val raw = String(file.readBytes(), Charsets.ISO_8859_1)
            assertFalse("${file.name} holds the key in the clear", raw.contains(TEST_CONFIG.apiKey) || raw.contains(TEST_CONFIG.projectId))
        }
    }

    @Test
    fun `nothing saved reads as not set up, and clear removes it`() {
        val store = GeminiStore(folder.newFolder(), JvmCipher())
        assertNull(store.read())
        store.write(GeminiSetup(TEST_CONFIG))
        store.clear()
        assertNull(store.read())
    }

    @Test
    fun `a file sealed with another key is deleted and reads as not set up`() {
        val dir = folder.newFolder()
        GeminiStore(dir, JvmCipher()).write(GeminiSetup(TEST_CONFIG))

        assertNull(GeminiStore(dir, JvmCipher()).read())
        assertFalse(File(dir, "setup.bin").exists())
    }
}

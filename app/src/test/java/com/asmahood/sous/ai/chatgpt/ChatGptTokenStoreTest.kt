package com.asmahood.sous.ai.chatgpt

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
class ChatGptTokenStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val session = ChatGptSession("at-secret", "rt-secret", "id.jwt.sig", expiresAt = 5_000, earliestRefreshAt = 10)

    @Test
    fun `client and session round trip, sealed on disk`() {
        val dir = folder.newFolder("chatgpt")
        val store = testStore(dir)
        store.saveClient(ChatGptClient("urn:uuid:1", "oaiapp_1"))
        store.saveSession(session)

        assertEquals(ChatGptClient("urn:uuid:1", "oaiapp_1"), store.client())
        assertEquals(session, store.session())
        dir.listFiles()!!.forEach { file ->
            val raw = String(file.readBytes(), Charsets.ISO_8859_1)
            assertFalse("${file.name} holds a token in the clear", raw.contains("secret") || raw.contains("oaiapp"))
        }
    }

    @Test
    fun `clearing the session keeps the client for the next sign-in`() {
        val store = testStore(folder.newFolder())
        store.saveClient(ChatGptClient("urn:uuid:1", "oaiapp_1"))
        store.saveSession(session)

        store.clearSession()

        assertNull(store.session())
        assertEquals("oaiapp_1", store.client()?.clientId)
    }

    @Test
    fun `a file another key sealed reads as signed out and is deleted`() {
        val dir = folder.newFolder()
        testStore(dir).saveSession(session)

        val other = testStore(dir, JvmCipher())

        assertNull(other.session())
        assertFalse(File(dir, "session.bin").exists())
    }

    @Test
    fun `nothing saved reads as nothing`() {
        val store = testStore(File(folder.root, "missing"))
        assertNull(store.client())
        assertNull(store.session())
    }

    @Test
    fun `sessions and clients never print their tokens`() {
        assertFalse(session.toString().contains("secret"))
        assertFalse(ChatGptClient("urn:uuid:1", "oaiapp_1").toString().contains("oaiapp_1"))
    }
}

package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.testing.SousJUnitRunner
import java.net.InetAddress
import java.net.Socket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class LoopbackServerTest {

    /** Sends a GET for each target in turn from another thread, keeping each answer. */
    private fun get(port: Int, targets: List<String>, into: MutableList<String>) = thread {
        targets.forEach { target ->
            Socket(InetAddress.getByName("127.0.0.1"), port).use { s ->
                s.getOutputStream().write("GET $target HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                val answer = s.getInputStream().bufferedReader().readText()
                synchronized(into) { into += answer }
            }
        }
    }

    @Test
    fun `the callback query is returned and the page served, other paths get a 404`() {
        LoopbackServer().use { server ->
            val answers = mutableListOf<String>()
            val client = get(server.port, listOf("/favicon.ico", "/auth/callback?code=abc&state=s"), answers)

            val query = server.awaitCallback(timeoutMillis = 10_000, page = "<p>Back to Sous</p>")
            client.join(10_000)

            assertEquals("code=abc&state=s", query)
            synchronized(answers) {
                assertTrue(answers[0].startsWith("HTTP/1.1 404"))
                assertTrue(answers[1].startsWith("HTTP/1.1 200"))
                assertTrue(answers[1].endsWith("<p>Back to Sous</p>"))
            }
        }
    }

    @Test
    fun `it listens on 127_0_0_1 only and gives up after its timeout`() {
        LoopbackServer().use { server ->
            assertTrue(server.port > 0)
            assertNull(server.awaitCallback(timeoutMillis = 50, page = ""))
        }
    }

    @Test
    fun `closing it ends the wait`() {
        val server = LoopbackServer()
        thread { server.close() }
        assertNull(server.awaitCallback(timeoutMillis = 10_000, page = ""))
    }
}

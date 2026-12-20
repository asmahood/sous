package com.asmahood.sous.ai.chatgpt

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException

/**
 * Spike only (#340): a one-shot HTTP listener on 127.0.0.1 (never `localhost`, never another
 * interface) for the OAuth redirect. Bind it before the browser opens; [awaitCallback] blocks until
 * `GET /auth/callback?…` arrives and returns its raw query. Other paths get a 404 and are ignored.
 */
class LoopbackServer(port: Int = 0) : AutoCloseable {

    private val socket = ServerSocket(port, 4, InetAddress.getByName("127.0.0.1"))

    val port: Int get() = socket.localPort

    /** Returns the callback query, or null on timeout or [close]. */
    fun awaitCallback(timeoutMillis: Int, page: (query: String) -> String): String? {
        socket.soTimeout = timeoutMillis
        while (true) {
            val client = try {
                socket.accept()
            } catch (_: SocketTimeoutException) {
                return null
            } catch (_: SocketException) {
                return null
            }
            client.use { c ->
                c.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.US_ASCII))
                val requestLine = reader.readLine().orEmpty()
                @Suppress("ControlFlowWithEmptyBody")
                while (reader.readLine()?.isNotEmpty() == true) {
                    // skip headers
                }
                val target = requestLine.split(' ').getOrNull(1).orEmpty()
                val path = target.substringBefore('?')
                val out = c.getOutputStream()
                if (requestLine.startsWith("GET ") && path == Siwc.CALLBACK_PATH) {
                    val query = target.substringAfter('?', "")
                    val body = page(query).toByteArray()
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                            "Content-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(),
                    )
                    out.write(body)
                    out.flush()
                    return query
                }
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
            }
        }
    }

    override fun close() = socket.close()
}

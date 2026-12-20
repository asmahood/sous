package com.asmahood.sous.ai.chatgpt

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException

/**
 * A one-shot HTTP listener on 127.0.0.1 (never `localhost`, never another interface) for the OAuth
 * redirect. Bind it before the browser opens; [awaitCallback] blocks until `GET /auth/callback?…`
 * arrives and returns its raw query. Other paths get a 404 and are ignored.
 */
class LoopbackServer(port: Int = 0) : AutoCloseable {

    private val socket = ServerSocket(port, BACKLOG, InetAddress.getByName("127.0.0.1"))

    val port: Int get() = socket.localPort

    /** Returns the callback query, or null on timeout or [close]. [page] is the HTML shown in the browser. */
    fun awaitCallback(timeoutMillis: Int, page: String): String? {
        try {
            socket.soTimeout = timeoutMillis
        } catch (_: SocketException) {
            return null // Already closed.
        }
        while (true) {
            val client = try {
                socket.accept()
            } catch (_: SocketTimeoutException) {
                return null
            } catch (_: SocketException) {
                return null
            }
            client.use { c ->
                c.soTimeout = CLIENT_TIMEOUT_MS
                val query = try {
                    val reader = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.US_ASCII))
                    val requestLine = reader.readLine().orEmpty()
                    while (reader.readLine()?.isNotEmpty() == true) {
                        // Skip the headers.
                    }
                    val target = requestLine.split(' ').getOrNull(1).orEmpty()
                    if (requestLine.startsWith("GET ") && target.substringBefore('?') == Siwc.CALLBACK_PATH) {
                        target.substringAfter('?', "")
                    } else {
                        null
                    }
                } catch (_: Exception) {
                    null
                }
                val out = c.getOutputStream()
                if (query != null) {
                    val body = page.toByteArray()
                    out.write(
                        (
                            "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                                "Content-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
                            ).toByteArray(),
                    )
                    out.write(body)
                    out.flush()
                    return query
                }
                runCatching {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                }
            }
        }
    }

    override fun close() = socket.close()

    private companion object {
        const val BACKLOG = 4
        const val CLIENT_TIMEOUT_MS = 10_000
    }
}

package com.asmahood.sous.data.web

import com.asmahood.sous.testing.SousJUnitRunner
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class HttpsPageFetcherTest {

    /** A scripted response for one URL. */
    private data class Response(
        val code: Int = 200,
        val headers: Map<String, String> = mapOf("Content-Type" to "text/html; charset=utf-8"),
        val body: ByteArray = "<html>recipe</html>".toByteArray(),
        val connectError: IOException? = null,
        val readError: IOException? = null,
    )

    /** An [HttpsURLConnection] that answers with [response] and never touches the network. */
    private class FakeConnection(url: URL, private val response: Response) : HttpsURLConnection(url) {
        var disconnected = false

        override fun connect() {
            // Leaves `connected` false so the test can still read the request properties.
            response.connectError?.let { throw it }
        }

        override fun getResponseCode(): Int = response.code

        override fun getHeaderField(name: String?): String? =
            response.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        override fun getContentLengthLong(): Long = getHeaderField("Content-Length")?.toLong() ?: -1

        override fun getInputStream(): InputStream {
            val error = response.readError ?: return ByteArrayInputStream(response.body)
            return object : InputStream() {
                override fun read(): Int = throw error
                override fun read(b: ByteArray, off: Int, len: Int): Int = throw error
            }
        }

        override fun disconnect() {
            disconnected = true
        }

        override fun usingProxy() = false
        override fun getCipherSuite(): String = "TEST"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }

    private val responses = mutableMapOf<String, Response>()
    private val opened = mutableListOf<FakeConnection>()

    private val dispatcher = StandardTestDispatcher()
    private val fetcher = HttpsPageFetcher(dispatcher) { url ->
        val response = responses[url.toString()] ?: error("No response scripted for $url")
        FakeConnection(url, response).also { opened += it }
    }

    private fun redirect(to: String, code: Int = 302) = Response(code = code, headers = mapOf("Location" to to), body = ByteArray(0))

    // URLs

    @Test
    fun `a page is fetched with its html and final url`() = runTest(dispatcher) {
        responses["https://example.com/soup"] = Response()

        assertEquals(FetchResult.Page("<html>recipe</html>", "https://example.com/soup"), fetcher.fetchPage("https://example.com/soup"))
    }

    @Test
    fun `an http url is upgraded to https`() = runTest(dispatcher) {
        responses["https://example.com/soup?id=1"] = Response()

        val result = fetcher.fetchPage("http://example.com/soup?id=1")

        assertEquals("https://example.com/soup?id=1", (result as FetchResult.Page).finalUrl)
        assertEquals(listOf("https://example.com/soup?id=1"), opened.map { it.url.toString() })
    }

    @Test
    fun `an http url's explicit port 80 is dropped when upgraded`() = runTest(dispatcher) {
        responses["https://example.com/soup"] = Response()

        assertTrue(fetcher.fetchPage("http://example.com:80/soup") is FetchResult.Page)
    }

    @Test
    fun `other schemes and malformed urls fail without a connection`() = runTest(dispatcher) {
        for (url in listOf("ftp://example.com/soup", "file:///sdcard/soup.html", "content://x/y", "not a url", "https:///nohost", "")) {
            assertEquals(url, FetchResult.Failed, fetcher.fetchPage(url))
        }
        assertTrue(opened.isEmpty())
    }

    // Redirects

    @Test
    fun `a redirect is followed and the final url is its target`() = runTest(dispatcher) {
        responses["https://example.com/a"] = redirect("https://www.example.com/b", code = 301)
        responses["https://www.example.com/b"] = Response()

        assertEquals("https://www.example.com/b", (fetcher.fetchPage("https://example.com/a") as FetchResult.Page).finalUrl)
    }

    @Test
    fun `a relative redirect resolves against the current url`() = runTest(dispatcher) {
        responses["https://example.com/recipes/a"] = redirect("b?x=1", code = 307)
        responses["https://example.com/recipes/b?x=1"] = Response()

        assertEquals("https://example.com/recipes/b?x=1", (fetcher.fetchPage("https://example.com/recipes/a") as FetchResult.Page).finalUrl)
    }

    @Test
    fun `a redirect to http is refused`() = runTest(dispatcher) {
        responses["https://example.com/a"] = redirect("http://example.com/b")

        assertEquals(FetchResult.Failed, fetcher.fetchPage("https://example.com/a"))
        assertEquals(1, opened.size)
    }

    @Test
    fun `a redirect without a location fails`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(code = 302, headers = emptyMap())

        assertEquals(FetchResult.Failed, fetcher.fetchPage("https://example.com/a"))
    }

    @Test
    fun `five redirects are followed`() = runTest(dispatcher) {
        for (i in 0 until 5) responses["https://example.com/$i"] = redirect("/${i + 1}")
        responses["https://example.com/5"] = Response()

        assertEquals("https://example.com/5", (fetcher.fetchPage("https://example.com/0") as FetchResult.Page).finalUrl)
    }

    @Test
    fun `a sixth redirect fails`() = runTest(dispatcher) {
        for (i in 0 until 6) responses["https://example.com/$i"] = redirect("/${i + 1}")
        responses["https://example.com/6"] = Response()

        assertEquals(FetchResult.Failed, fetcher.fetchPage("https://example.com/0"))
        assertEquals(6, opened.size)
    }

    // Responses

    @Test
    fun `a non-2xx status is an http error`() = runTest(dispatcher) {
        responses["https://example.com/gone"] = Response(code = 404)

        assertEquals(FetchResult.HttpError(404), fetcher.fetchPage("https://example.com/gone"))
    }

    @Test
    fun `a page that isn't html is not html`() = runTest(dispatcher) {
        responses["https://example.com/a.txt"] = Response(headers = mapOf("Content-Type" to "text/plain"))
        responses["https://example.com/none"] = Response(headers = emptyMap())

        assertEquals(FetchResult.NotHtml, fetcher.fetchPage("https://example.com/a.txt"))
        assertEquals(FetchResult.NotHtml, fetcher.fetchPage("https://example.com/none"))
    }

    @Test
    fun `an xhtml page is html`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(headers = mapOf("Content-Type" to "Application/XHTML+XML"))

        assertTrue(fetcher.fetchPage("https://example.com/a") is FetchResult.Page)
    }

    @Test
    fun `the page is decoded with its charset`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(
            headers = mapOf("Content-Type" to "text/html; charset=\"ISO-8859-1\""),
            body = "crème brûlée".toByteArray(Charsets.ISO_8859_1),
        )
        responses["https://example.com/b"] = Response(
            headers = mapOf("Content-Type" to "text/html; charset=nonsense"),
            body = "crème".toByteArray(),
        )

        assertEquals("crème brûlée", (fetcher.fetchPage("https://example.com/a") as FetchResult.Page).html)
        assertEquals("crème", (fetcher.fetchPage("https://example.com/b") as FetchResult.Page).html)
    }

    // Size caps

    @Test
    fun `a page at the cap is fetched`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(body = ByteArray(HttpsPageFetcher.PAGE_CAP_BYTES.toInt()) { 'a'.code.toByte() })

        assertEquals(HttpsPageFetcher.PAGE_CAP_BYTES.toInt(), (fetcher.fetchPage("https://example.com/a") as FetchResult.Page).html.length)
    }

    @Test
    fun `a page over the cap is too large when counted while reading`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(body = ByteArray(HttpsPageFetcher.PAGE_CAP_BYTES.toInt() + 1))

        assertEquals(FetchResult.TooLarge, fetcher.fetchPage("https://example.com/a"))
    }

    @Test
    fun `a page whose length is over the cap is too large without reading`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(
            headers = mapOf("Content-Type" to "text/html", "Content-Length" to "${HttpsPageFetcher.PAGE_CAP_BYTES + 1}"),
            readError = IOException("read"),
        )

        assertEquals(FetchResult.TooLarge, fetcher.fetchPage("https://example.com/a"))
    }

    @Test
    fun `a page that lies about its length is still capped`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(
            headers = mapOf("Content-Type" to "text/html", "Content-Length" to "10"),
            body = ByteArray(HttpsPageFetcher.PAGE_CAP_BYTES.toInt() + 1),
        )

        assertEquals(FetchResult.TooLarge, fetcher.fetchPage("https://example.com/a"))
    }

    @Test
    fun `an image over its cap is too large`() = runTest(dispatcher) {
        responses["https://example.com/a.jpg"] = Response(
            headers = mapOf("Content-Type" to "image/jpeg"),
            body = ByteArray(HttpsPageFetcher.IMAGE_CAP_BYTES.toInt() + 1),
        )

        assertEquals(FetchResult.TooLarge, fetcher.fetchImage("https://example.com/a.jpg"))
    }

    // Images

    @Test
    fun `an image returns its bytes`() = runTest(dispatcher) {
        val bytes = byteArrayOf(1, 2, 3)
        responses["https://example.com/a.jpg"] = Response(headers = mapOf("Content-Type" to "image/jpeg"), body = bytes)

        val result = fetcher.fetchImage("https://example.com/a.jpg")

        assertArrayEquals(bytes, (result as FetchResult.Image).bytes)
        assertEquals("image/*", opened.single().getRequestProperty("Accept"))
    }

    @Test
    fun `an image that isn't an image type fails`() = runTest(dispatcher) {
        responses["https://example.com/a.jpg"] = Response()

        assertEquals(FetchResult.Failed, fetcher.fetchImage("https://example.com/a.jpg"))
    }

    // Errors

    @Test
    fun `no connection is offline`() = runTest(dispatcher) {
        val errors = listOf(
            UnknownHostException("example.com"),
            ConnectException("refused"),
            NoRouteToHostException("no route"),
            SocketTimeoutException("connect timed out"),
        )
        for (error in errors) {
            responses["https://example.com/a"] = Response(connectError = error)
            assertEquals(error.toString(), FetchResult.Offline, fetcher.fetchPage("https://example.com/a"))
        }
    }

    @Test
    fun `a read timeout fails rather than being offline`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(readError = SocketTimeoutException("read timed out"))

        assertEquals(FetchResult.Failed, fetcher.fetchPage("https://example.com/a"))
    }

    @Test
    fun `a tls error fails`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(connectError = SSLHandshakeException("bad cert"))

        assertEquals(FetchResult.Failed, fetcher.fetchPage("https://example.com/a"))
    }

    // Request

    @Test
    fun `the request has timeouts, no automatic redirects, no cache, no cookies and a generic user agent`() = runTest(dispatcher) {
        responses["https://example.com/a"] = redirect("/b")
        responses["https://example.com/b"] = Response()

        fetcher.fetchPage("https://example.com/a")

        assertEquals(2, opened.size)
        for (connection in opened) {
            assertEquals(10_000, connection.connectTimeout)
            assertEquals(15_000, connection.readTimeout)
            assertFalse(connection.instanceFollowRedirects)
            assertFalse(connection.useCaches)
            assertEquals("Mozilla/5.0 (Linux; Android) Sous", connection.getRequestProperty("User-Agent"))
            assertNull(connection.getRequestProperty("Cookie"))
            assertTrue(connection.disconnected)
        }
    }

    @Test
    fun `the connection is closed after an error`() = runTest(dispatcher) {
        responses["https://example.com/a"] = Response(readError = IOException("reset"))

        fetcher.fetchPage("https://example.com/a")

        assertTrue(opened.single().disconnected)
    }
}

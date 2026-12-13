package com.asmahood.sous.data.web

import com.asmahood.sous.di.IoDispatcher
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.MalformedURLException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.net.UnknownHostException
import java.nio.charset.Charset
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What fetching a page or an image gave. */
sealed interface FetchResult {
    /** The page's [html], fetched from [finalUrl] after any redirects. */
    data class Page(val html: String, val finalUrl: String) : FetchResult

    /** The image's undecoded [bytes]. */
    class Image(val bytes: ByteArray) : FetchResult

    /** The device couldn't reach the site: no connection, no DNS, or the connection timed out. */
    data object Offline : FetchResult

    /** The site answered with a status other than 2xx. */
    data class HttpError(val code: Int) : FetchResult

    /** The response is bigger than allowed ([HttpsPageFetcher.PAGE_CAP_BYTES], [HttpsPageFetcher.IMAGE_CAP_BYTES]). */
    data object TooLarge : FetchResult

    /** The page isn't HTML. */
    data object NotHtml : FetchResult

    /** Anything else: not an https (or http) URL, a redirect off https, too many redirects, a TLS or read error. */
    data object Failed : FetchResult
}

/**
 * Fetches a web page the user shared, and its recipe image. Sous's only network use: nothing calls
 * this except in answer to a share.
 */
interface PageFetcher {
    /** Fetches the HTML page at [url]: a [FetchResult.Page] or a failure. */
    suspend fun fetchPage(url: String): FetchResult

    /** Fetches the image at [url]: a [FetchResult.Image] or a failure. */
    suspend fun fetchImage(url: String): FetchResult
}

/** Opens a connection to an https [URL]; tests pass a fake connection. */
fun interface ConnectionOpener {
    @Throws(IOException::class)
    fun open(url: URL): HttpsURLConnection
}

/**
 * [PageFetcher] over [HttpsURLConnection]. HTTPS only (an http URL is upgraded; a redirect off https
 * is refused), redirects followed by hand up to [MAX_REDIRECTS], timeouts, size caps counted while
 * reading, no cookies or cache, and a generic User-Agent. Nothing is logged: a URL's query string
 * and a page's contents can be personal.
 */
@Singleton
class HttpsPageFetcher internal constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val opener: ConnectionOpener,
) : PageFetcher {

    @Inject
    constructor(@IoDispatcher ioDispatcher: CoroutineDispatcher) : this(ioDispatcher, DefaultOpener)

    override suspend fun fetchPage(url: String): FetchResult = fetch(url, Kind.PAGE)

    override suspend fun fetchImage(url: String): FetchResult = fetch(url, Kind.IMAGE)

    private enum class Kind(val accept: String, val cap: Long) {
        PAGE("text/html,application/xhtml+xml", PAGE_CAP_BYTES),
        IMAGE("image/*", IMAGE_CAP_BYTES),
    }

    private sealed interface Hop {
        data class Done(val result: FetchResult) : Hop
        data class Redirect(val to: URL) : Hop
    }

    private suspend fun fetch(url: String, kind: Kind): FetchResult = withContext(ioDispatcher) {
        var target = httpsUrl(url) ?: return@withContext FetchResult.Failed
        // The first request, then up to MAX_REDIRECTS more.
        repeat(MAX_REDIRECTS + 1) {
            when (val hop = hop(target, kind)) {
                is Hop.Done -> return@withContext hop.result
                is Hop.Redirect -> target = hop.to
            }
        }
        FetchResult.Failed
    }

    private suspend fun hop(url: URL, kind: Kind): Hop {
        var connection: HttpsURLConnection? = null
        var connected = false
        try {
            val c = opener.open(url)
            connection = c
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.connectTimeout = CONNECT_TIMEOUT_MS
            c.readTimeout = READ_TIMEOUT_MS
            c.setRequestProperty("User-Agent", USER_AGENT)
            c.setRequestProperty("Accept", kind.accept)
            // Called on its own so a connect timeout (offline) is told apart from a read timeout.
            c.connect()
            connected = true

            val code = c.responseCode
            if (code in REDIRECT_CODES) {
                val next = c.getHeaderField("Location")?.let { resolveRedirect(url, it) }
                return if (next != null) Hop.Redirect(next) else Hop.Done(FetchResult.Failed)
            }
            if (code !in 200..299) return Hop.Done(FetchResult.HttpError(code))

            val contentType = c.contentType
            val mediaType = contentType?.substringBefore(';')?.trim()?.lowercase()
            when (kind) {
                Kind.PAGE -> if (mediaType !in HTML_TYPES) return Hop.Done(FetchResult.NotHtml)
                Kind.IMAGE -> if (mediaType == null || !mediaType.startsWith("image/")) return Hop.Done(FetchResult.Failed)
            }
            if (c.contentLengthLong > kind.cap) return Hop.Done(FetchResult.TooLarge)

            val bytes = c.inputStream.use { readCapped(it, kind.cap) } ?: return Hop.Done(FetchResult.TooLarge)
            return Hop.Done(
                when (kind) {
                    Kind.PAGE -> FetchResult.Page(String(bytes, charsetOf(contentType)), url.toString())
                    Kind.IMAGE -> FetchResult.Image(bytes)
                },
            )
        } catch (e: IOException) {
            return Hop.Done(if (isOffline(e, connected)) FetchResult.Offline else FetchResult.Failed)
        } finally {
            connection?.disconnect()
        }
    }

    /** Reads [input] to the end; null once it passes [cap] bytes, whatever Content-Length said. */
    private suspend fun readCapped(input: InputStream, cap: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) return out.toByteArray()
            total += read
            if (total > cap) return null
            out.write(buffer, 0, read)
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000
        const val MAX_REDIRECTS = 5
        const val PAGE_CAP_BYTES = 2L * 1024 * 1024
        const val IMAGE_CAP_BYTES = 8L * 1024 * 1024

        /** Generic on purpose: no app version, device or install identifiers. */
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android) Sous"

        private const val BUFFER_BYTES = 8 * 1024
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val HTML_TYPES = setOf("text/html", "application/xhtml+xml")

        private val DefaultOpener = ConnectionOpener { url ->
            url.openConnection() as? HttpsURLConnection ?: throw IOException("Not an https connection")
        }

        /**
         * [raw] as an https URL: https as is, http upgraded (dropping an explicit port 80), anything
         * else (another scheme, no host, malformed) null.
         */
        internal fun httpsUrl(raw: String): URL? {
            val uri = parse(raw.trim()) ?: return null
            val upgraded = when (uri.scheme?.lowercase()) {
                "https" -> uri
                "http" -> {
                    val authority = uri.rawAuthority ?: return null
                    val host = if (uri.port == 80) authority.removeSuffix(":80") else authority
                    parse(
                        "https://$host" + uri.rawPath.orEmpty() +
                            uri.rawQuery?.let { "?$it" }.orEmpty() + uri.rawFragment?.let { "#$it" }.orEmpty(),
                    ) ?: return null
                }
                else -> return null
            }
            return toUrl(upgraded)
        }

        /** A redirect's [location] resolved against [base]; null unless it's https. */
        private fun resolveRedirect(base: URL, location: String): URL? {
            val resolved = try {
                base.toURI().resolve(location.trim())
            } catch (e: URISyntaxException) {
                return null
            } catch (e: IllegalArgumentException) {
                return null
            }
            if (!resolved.scheme.equals("https", ignoreCase = true)) return null
            return toUrl(resolved)
        }

        private fun parse(raw: String): URI? = try {
            URI(raw)
        } catch (e: URISyntaxException) {
            null
        }

        private fun toUrl(uri: URI): URL? {
            if (uri.host.isNullOrEmpty()) return null
            return try {
                uri.toURL()
            } catch (e: MalformedURLException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        }

        private fun charsetOf(contentType: String?): Charset {
            val name = contentType?.split(';')?.drop(1)
                ?.map { it.trim() }
                ?.firstOrNull { it.startsWith("charset=", ignoreCase = true) }
                ?.substringAfter('=')
                ?.trim('"', ' ')
                ?: return Charsets.UTF_8
            return try {
                Charset.forName(name)
            } catch (e: IllegalArgumentException) {
                // IllegalCharsetNameException and UnsupportedCharsetException are both IllegalArgumentExceptions.
                Charsets.UTF_8
            }
        }

        /** No connection or no DNS, or the connection (not a read) timed out. */
        private fun isOffline(e: IOException, connected: Boolean): Boolean = when (e) {
            is UnknownHostException, is ConnectException, is NoRouteToHostException -> true
            is SocketTimeoutException -> !connected
            else -> false
        }
    }
}

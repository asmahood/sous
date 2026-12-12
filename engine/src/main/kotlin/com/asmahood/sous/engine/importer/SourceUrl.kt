package com.asmahood.sous.engine.importer

import java.net.URI
import java.net.URISyntaxException

/**
 * Source-URL helpers for importing: find the URL in text shared to the app, and normalise a
 * URL so two links to the same page compare equal when looking for a duplicate recipe.
 *
 * Pure and offline, and never throws.
 */
object SourceUrl {

    private val candidate = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private const val TRAILING_PUNCTUATION = ".,;:!?'\""
    private val closers = mapOf(')' to '(', ']' to '[', '}' to '{')
    private val trackingParams = setOf("fbclid", "gclid")
    private val defaultPorts = mapOf("http" to 80, "https" to 443)

    /**
     * The first http(s) URL in [sharedText], or null when there's none. Chrome shares a page
     * as `Title\nhttps://…`; other apps put the link anywhere in their text. Punctuation after
     * the link (`.`, `,`, `)` and the like) isn't part of it, but a bracket the link opened
     * itself, as in `…/Pasta_(dish)`, is kept.
     */
    fun extract(sharedText: String): String? = candidate.findAll(sharedText)
        .map { trimTrailing(it.value) }
        .firstOrNull { url -> url.substringAfter("://").isNotEmpty() }

    private fun trimTrailing(raw: String): String {
        var url = raw
        while (url.isNotEmpty()) {
            val last = url.last()
            val opener = closers[last]
            val trailing = last in TRAILING_PUNCTUATION ||
                (opener != null && url.count { it == last } > url.count { it == opener })
            if (!trailing) break
            url = url.dropLast(1)
        }
        return url
    }

    /**
     * [url] in a canonical form for duplicate comparison: scheme and host lowercased, `http`
     * made `https`, the scheme's default port dropped, the fragment dropped, `utm_*`, `fbclid`
     * and `gclid` query parameters removed (the others kept in order, as written), and one
     * trailing `/` trimmed from the path. `www.` is kept, since another host may be another
     * site. Text that isn't an absolute http(s) URL comes back trimmed but otherwise as given.
     */
    fun normalise(url: String): String {
        val trimmed = url.trim()
        val uri = try {
            URI(trimmed)
        } catch (e: URISyntaxException) {
            return trimmed
        }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host
        if (scheme !in defaultPorts || uri.isOpaque || host.isNullOrEmpty()) return trimmed
        return buildString {
            append("https://")
            uri.rawUserInfo?.let { append(it).append('@') }
            append(host.lowercase())
            if (uri.port != -1 && uri.port != defaultPorts[scheme]) append(':').append(uri.port)
            append(uri.rawPath.orEmpty().removeSuffix("/"))
            val query = uri.rawQuery.orEmpty().split('&').filter { param ->
                val name = param.substringBefore('=').lowercase()
                param.isNotEmpty() && !name.startsWith("utm_") && name !in trackingParams
            }
            if (query.isNotEmpty()) append('?').append(query.joinToString("&"))
        }
    }
}

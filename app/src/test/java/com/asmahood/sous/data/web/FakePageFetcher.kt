package com.asmahood.sous.data.web

import kotlinx.coroutines.CompletableDeferred

/**
 * A [PageFetcher] a test drives by hand, with no network: each URL answers from [pages] or
 * [images] ([FetchResult.Failed] when it isn't there), and every request is recorded.
 */
class FakePageFetcher : PageFetcher {

    /** What [fetchPage] answers, by URL. */
    val pages = mutableMapOf<String, FetchResult>()

    /** What [fetchImage] answers, by URL. */
    val images = mutableMapOf<String, FetchResult>()

    /** The URLs passed to [fetchPage], in order. */
    val pageRequests = mutableListOf<String>()

    /** The URLs passed to [fetchImage], in order. */
    val imageRequests = mutableListOf<String>()

    /** When set, page fetches wait for it before answering, so a test can look mid-fetch. */
    var pageGate: CompletableDeferred<Unit>? = null

    override suspend fun fetchPage(url: String): FetchResult {
        pageRequests += url
        pageGate?.await()
        return pages[url] ?: FetchResult.Failed
    }

    override suspend fun fetchImage(url: String): FetchResult {
        imageRequests += url
        return images[url] ?: FetchResult.Failed
    }
}

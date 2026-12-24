package org.finalstretch.rxcall.core

import com.google.gson.Gson
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Talks directly to api.fda.gov from the device. No proxy, no key, nothing in
 * between that could log what someone takes — see the root `CLAUDE.md`.
 *
 * Rate limits without a key are 240 requests/minute and 1,000/day per IP, far
 * more than one phone checking its own list will use.
 *
 * Ported from the client half of `ios/Rxcall/Rxcall/Core/OpenFDAClient.swift`.
 * Not pinned by a fixture: what has to agree across platforms is the matching
 * and the ordering, which `RecallMatcher` owns. This only has to fetch.
 */
class OpenFDAClient(private val openConnection: (URL) -> HttpURLConnection = ::defaultConnection) {

    /**
     * Ongoing recalls whose product description mentions [name], newest first.
     * Text search deliberately — see `docs/openfda-notes.md`, finding 2.
     */
    fun ongoingRecalls(mentioning: String): List<Recall> {
        val term = mentioning.trim().replace("\"", "")
        if (term.isEmpty()) return emptyList()

        val url = URL(
            BASE +
                "?search=" + encode("product_description:\"$term\" AND status:Ongoing") +
                "&sort=" + encode("recall_initiation_date:desc") +
                "&limit=100",
        )

        val connection = openConnection(url)
        try {
            // openFDA answers a search with no hits with HTTP 404, not an empty list.
            if (connection.responseCode == HttpURLConnection.HTTP_NOT_FOUND) return emptyList()
            if (connection.responseCode !in 200..299) {
                throw IOException("openFDA returned ${connection.responseCode}")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return Gson().fromJson(body, Envelope::class.java).results.orEmpty()
        } finally {
            connection.disconnect()
        }
    }

    /** Ongoing recalls mentioning any of the medication's names, de-duplicated. */
    fun ongoingRecalls(medication: Medication): List<Recall> {
        val seen = mutableSetOf<String>()
        val all = mutableListOf<Recall>()
        for (term in medication.searchTerms) {
            for (recall in ongoingRecalls(mentioning = term)) {
                if (seen.add(recall.id)) all.add(recall)
            }
        }
        return all
    }

    private class Envelope(val results: List<Recall>? = null)

    companion object {
        private const val BASE = "https://api.fda.gov/drug/enforcement.json"

        private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

        private fun defaultConnection(url: URL): HttpURLConnection =
            (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 15_000
            }
    }
}

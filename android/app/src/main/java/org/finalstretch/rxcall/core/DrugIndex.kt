package org.finalstretch.rxcall.core

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import java.util.Locale

/** One marketed drug: a brand name (if it has one) and its generic name. */
data class DrugEntry(
    @SerializedName("b") val brand: String? = null,
    @SerializedName("g") val generic: String = "",
) {
    val id: String get() = "${brand ?: ""}|$generic"

    /** What to show in a list: "Synjardy XR" or "Lisinopril". */
    val displayName: String get() = brand ?: generic.capitalizedFirst()

    /** Generic shown under a brand; nothing under a plain generic. */
    val subtitle: String? get() = if (brand == null) null else generic

    /**
     * The name the person would recognise and the first active ingredient —
     * the two terms worth searching the recall feed for.
     */
    val searchTerms: List<String>
        get() {
            val terms = mutableListOf(displayName)
            // Swift's split(whereSeparator:) drops empty pieces, so this is the
            // first non-empty segment, not simply the first.
            val ingredient = generic.split(',', '/')
                .firstOrNull { it.isNotEmpty() }
                ?.split(" and ")?.first()
                ?.trim()
                ?: generic
            if (ingredient.lowercase(Locale.US) != displayName.lowercase(Locale.US)) {
                terms.add(ingredient)
            }
            return terms
        }
}

/**
 * The bundled list of drug names, built by `tools/build_drug_index.py` from
 * openFDA's NDC dataset. Lives entirely on the device; used for autocomplete
 * and for recognising a drug name in text read off a label.
 *
 * Ported from `ios/Rxcall/Rxcall/Core/DrugIndex.swift`. The data is read from
 * `shared/data/drug-index.json` (synced into assets by `tools/sync_shared.py`),
 * never transcribed. Exercised through `shared/fixtures/scanning/`, which votes
 * on real label text and so depends on every ranking rule here.
 */
class DrugIndex(val entries: List<DrugEntry>) {

    private class Searchable(val entry: DrugEntry, val brand: String, val generic: String)

    private val searchable = entries.map {
        Searchable(it, it.brand?.lowercase(Locale.US) ?: "", it.generic.lowercase(Locale.US))
    }

    /**
     * Autocomplete. Prefix matches on the name first (brand, or the generic when
     * there's no brand), then on a brand's generic, then any word, then anywhere
     * in the name; shorter names first within a tier.
     */
    fun suggestions(query: String, limit: Int = 8): List<DrugEntry> {
        val q = query.trim().lowercase(Locale.US)
        if (q.length < 2) return emptyList()

        val scored = mutableListOf<Scored>()
        for (s in searchable) {
            val name = if (s.brand.isEmpty()) s.generic else s.brand
            val tier = when {
                name.startsWith(q) -> 0
                s.generic.startsWith(q) -> 1
                (s.brand + " " + s.generic).contains(" $q") -> 2
                s.brand.contains(q) || s.generic.contains(q) -> 3
                else -> continue
            }
            scored.add(Scored(tier, s.entry.displayName.length, s.entry))
        }
        return scored
            .sortedWith(compareBy({ it.tier }, { it.nameLength }))
            .take(limit)
            .map { it.entry }
    }

    private class Scored(val tier: Int, val nameLength: Int, val entry: DrugEntry)

    /**
     * Entries whose name starts with `word` — a partial read off the edge of a
     * curved label. Nothing looser: "tablet" must not suggest "Antacid Tablets".
     */
    fun prefixMatches(word: String, limit: Int = 2): List<DrugEntry> {
        val w = word.lowercase(Locale.US)
        val out = mutableListOf<DrugEntry>()
        for (s in searchable) {
            val name = if (s.brand.isEmpty()) s.generic else s.brand
            if (name.startsWith(w) && name.length > w.length) {
                out.add(s.entry)
                if (out.size == limit) break
            }
        }
        return out
    }

    /**
     * Drug names that appear in a block of text (e.g. lines read off a bottle).
     * A brand counts when the brand itself is present. A generic counts when its
     * ingredient is present — but only for the plain generic entry, because
     * seeing "metformin" is no evidence for Glumetza in particular. Brand hits
     * first, then longer names, so "Synjardy XR" beats "Synjardy" beats
     * "metformin".
     */
    fun matches(inText: String): List<DrugEntry> {
        val haystack = " " + NON_ALPHANUMERIC.replace(inText.lowercase(Locale.US), " ") + " "

        // Note the needle is not lowercased, matching iOS: the pattern strips
        // anything outside [a-z0-9], so an ingredient recorded with capitals in
        // the index can never match. The index is lowercase in practice.
        fun present(name: String): Boolean {
            if (name.length < 4) return false
            return haystack.contains(" " + NON_ALPHANUMERIC.replace(name, " ") + " ")
        }

        val found = mutableListOf<Pair<Int, DrugEntry>>()
        val seenNames = mutableSetOf<String>()

        for (s in searchable) {
            val ingredient = s.entry.searchTerms.lastOrNull()?.lowercase(Locale.US) ?: ""
            val tier: Int
            if (s.brand.isNotEmpty()) {
                if (!present(s.brand)) continue
                tier = 0
            } else {
                // Every ingredient of a combination has to be there — "ibuprofen"
                // alone is no evidence for "ibuprofen and famotidine". Short
                // ingredient names ("iron", "mouth" from a malformed record)
                // match ordinary label words too often to be worth surfacing.
                val ingredients = s.entry.generic.split(" and ")
                if (ingredient.length < 6 || !ingredients.all(::present)) continue
                tier = 1
            }
            if (seenNames.add(s.entry.displayName.lowercase(Locale.US))) {
                found.add(tier to s.entry)
            }
        }

        return found
            .sortedWith(compareBy({ it.first }, { -it.second.displayName.length }))
            .map { it.second }
    }

    companion object {
        private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")

        /** A missing or unreadable index just means no suggestions; typing still works. */
        fun fromJson(json: String): DrugIndex {
            val entries: List<DrugEntry> = try {
                Gson().fromJson(json, object : TypeToken<List<DrugEntry>>() {}.type)
            } catch (_: Exception) {
                emptyList()
            }
            return DrugIndex(entries)
        }
    }
}

private fun String.capitalizedFirst(): String =
    if (isEmpty()) this else substring(0, 1).uppercase(Locale.US) + substring(1)

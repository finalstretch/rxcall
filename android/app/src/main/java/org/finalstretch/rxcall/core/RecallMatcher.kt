package org.finalstretch.rxcall.core

import java.util.Locale

/**
 * Matches recalls against a medication and grades the confidence.
 *
 * Ported from the `RecallMatcher` half of
 * `ios/Rxcall/Rxcall/Core/OpenFDAClient.swift`. Pinned by
 * `shared/fixtures/matching/`. The network half is deliberately not here: the
 * query itself is trivial, and what has to agree across platforms is the
 * ordering and the confidence grade, not how the bytes arrive.
 */
object RecallMatcher {

    fun matches(medication: Medication, recalls: List<Recall>): List<RecallMatch> {
        val userNdcs = medication.ndc?.let(::candidateNdcs) ?: emptySet()
        val strength = medication.strength?.let(::normalizeStrength)

        return recalls
            .map { recall ->
                val confidence =
                    if (userNdcs.isNotEmpty() && recall.allNdcs.any { it in userNdcs }) {
                        MatchConfidence.NDC
                    } else {
                        MatchConfidence.NAME
                    }
                RecallMatch(
                    recall = recall,
                    confidence = confidence,
                    mentionsStrength = mentionsStrength(recall, strength),
                )
            }
            // Certain matches first; then ones naming the bottle's strength;
            // then most serious; then newest. Dates are yyyyMMdd, so comparing
            // the strings descending is the same as comparing the dates.
            //
            // Recalls that tie on all four keys keep their input order. Kotlin
            // guarantees that — `sortedWith` is a stable sort — and Swift's
            // `sorted(by:)` does not, though in practice it is for the small
            // lists one medication produces. See `shared/PARITY.md`.
            .sortedWith(
                compareBy<RecallMatch> { if (it.confidence == MatchConfidence.NDC) 0 else 1 }
                    .thenBy { if (it.mentionsStrength) 0 else 1 }
                    .thenBy { it.recall.severityRank }
                    .thenByDescending { it.recall.recallInitiationDate },
            )
    }

    /**
     * Whether the recall's description names the strength on the bottle.
     *
     * An empty or whitespace-only strength matches nothing. Swift's
     * `String.contains("")` is false, Kotlin's is true, and without this the
     * two platforms would disagree about a person who typed a space into the
     * strength field — every recall would claim to name their strength.
     */
    private fun mentionsStrength(recall: Recall, normalizedStrength: String?): Boolean {
        if (normalizedStrength.isNullOrEmpty()) return false
        return normalizeStrength(recall.productDescription).contains(normalizedStrength)
    }

    /** "500 MG", "500mg", "500 mg" all become "500mg" for comparison. */
    fun normalizeStrength(text: String): String =
        text.lowercase(Locale.US).replace(WHITESPACE, "")

    /**
     * Labeler-product forms an entered NDC could correspond to, for comparing
     * against openFDA's hyphenated `product_ndc`.
     *
     * Typed with hyphens ("68462-521-90") the split is known. Read from a
     * barcode it's ten bare digits, and the FDA allows three layouts
     * (4-4-2, 5-3-2, 5-4-1), so all three splits are tried.
     */
    fun candidateNdcs(raw: String): Set<String> {
        // Swift's `split(separator:)` drops empty pieces; Kotlin's keeps them.
        val parts = raw.split("-").filter { it.isNotEmpty() }
        if (parts.size >= 2) return setOf("${parts[0]}-${parts[1]}")

        val digits = raw.filter { it.isDigit() }
        if (digits.length != 10) return setOf(raw)
        return setOf(
            "${digits.take(4)}-${digits.drop(4).take(4)}",
            "${digits.take(5)}-${digits.drop(5).take(3)}",
            "${digits.take(5)}-${digits.drop(5).take(4)}",
        )
    }

    private val WHITESPACE = Regex("""\s+""")
}

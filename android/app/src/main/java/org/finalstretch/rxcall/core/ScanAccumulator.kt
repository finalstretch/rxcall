package org.finalstretch.rxcall.core

import java.util.Locale

/**
 * Collects what the camera reads off a label over many frames and votes on what
 * the medication, NDC and lot number are. A curved label is only ever partly
 * readable in one frame, and OCR garbles a word one frame and gets it right the
 * next, so nothing is trusted from a single read.
 *
 * Ported from `ios/Rxcall/Rxcall/Core/ScanAccumulator.swift` and pinned by
 * `shared/fixtures/scanning/`. The camera itself is not here: iOS uses VisionKit
 * and Android will use ML Kit, both on-device, and what has to agree is the
 * voting, not how the text arrives.
 *
 * @param now wall clock in milliseconds. Injectable so the fixture tests can
 *   step past the frame throttle without sleeping; production passes the real
 *   clock.
 */
class ScanAccumulator(
    private val index: DrugIndex,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Candidate(
        val entry: DrugEntry,
        val votes: Int,
        /**
         * Distinct frames it was seen in. One frame is never enough: a stray
         * word on the packaging can look like a product name.
         */
        val frames: Int,
    ) {
        val id: String get() = entry.id
    }

    var candidates: List<Candidate> = emptyList()
        private set
    var ndc: String? = null
        private set
    var lotNumber: String? = null
        private set
    var strength: String? = null
        private set
    var framesSeen = 0
        private set

    /**
     * When the camera last read a line it hadn't seen before. Goes quiet when
     * the person has stopped turning the bottle or is showing the same side.
     */
    var lastNewReadAt: Long? = null
        private set

    private val seenLines = mutableSetOf<String>()

    private class Tally(val entry: DrugEntry, var votes: Int, var frames: Int)

    // Insertion-ordered, so recalls that tie on every ranking key fall back to
    // the order they were first seen. Swift's Dictionary has no order at all;
    // see shared/PARITY.md.
    private val drugVotes = LinkedHashMap<String, Tally>()
    private val votedThisFrame = mutableSetOf<String>()
    private val ndcVotes = LinkedHashMap<String, Int>()
    private val lotVotes = LinkedHashMap<String, Int>()
    private val strengthVotes = LinkedHashMap<String, Int>()
    private var lastProcessed = Long.MIN_VALUE

    val leader: DrugEntry? get() = candidates.firstOrNull()?.entry

    /** True once one drug has clearly pulled ahead. */
    val isStable: Boolean
        get() {
            val top = candidates.firstOrNull() ?: return false
            val second = candidates.getOrNull(1)?.votes ?: 0
            return top.frames >= 2 && top.votes >= STABLE_VOTES && top.votes - second >= STABLE_LEAD
        }

    /**
     * Something's still missing and nothing new has been read for a while —
     * time to suggest a different side of the bottle.
     */
    val isStalled: Boolean
        get() {
            val last = lastNewReadAt ?: return false
            if (isStable && ndc != null && lotNumber != null) return false
            return now() - last > STALL_AFTER_MS
        }

    /**
     * Feed one frame's worth of recognised text lines and barcode payloads.
     * Frames arriving faster than a few per second are skipped; matching
     * against the whole index per frame isn't free.
     */
    fun ingest(textLines: List<String>, barcodes: List<String> = emptyList()) {
        val t = now()
        if (lastProcessed != Long.MIN_VALUE && t - lastProcessed <= THROTTLE_MS) return
        lastProcessed = t
        framesSeen += 1
        votedThisFrame.clear()

        val text = textLines.joinToString("\n")
        for (line in textLines) {
            if (line.length >= 4 && seenLines.add(line)) lastNewReadAt = t
        }

        // A brand name seen on the label counts for 4, an ingredient for 3, and
        // a long word that's the start of a drug name (the rest cut off by the
        // label's curve) for 1.
        for (entry in index.matches(text).take(5)) {
            vote(entry, if (entry.brand == null) 3 else 4)
        }
        for (word in text.split(NON_LETTERS)) {
            if (word.length < 6) continue
            for (entry in index.prefixMatches(word)) vote(entry, 1)
        }

        for (code in ndcs(text)) ndcVotes[code] = (ndcVotes[code] ?: 0) + 1
        for (code in barcodes.mapNotNull(::ndcFromBarcode)) ndcVotes[code] = (ndcVotes[code] ?: 0) + 3
        for (code in barcodes.mapNotNull(::lotFromBarcode)) lotVotes[code] = (lotVotes[code] ?: 0) + 3
        for (lot in lots(text)) lotVotes[lot] = (lotVotes[lot] ?: 0) + 1
        for (st in strengths(text)) strengthVotes[st] = (strengthVotes[st] ?: 0) + 1

        candidates = drugVotes.values
            .map { Candidate(it.entry, it.votes, it.frames) }
            // Most votes first; on a tie the shorter display name, so
            // "Hydrocortisone" beats "hydrocortisone acetate pramoxine HCl".
            .sortedWith(
                compareByDescending<Candidate> { it.votes }
                    .thenBy { it.entry.displayName.length },
            )
        ndc = ndcVotes.maxByOrNull { it.value }?.key
        lotNumber = lotVotes.maxByOrNull { it.value }?.key
        strength = strengthVotes.maxByOrNull { it.value }?.key
    }

    private fun vote(entry: DrugEntry, weight: Int) {
        val tally = drugVotes.getOrPut(entry.id) { Tally(entry, 0, 0) }
        tally.votes += weight
        if (votedThisFrame.add(entry.id)) tally.frames += 1
    }

    companion object {
        /**
         * Votes the leading drug needs, and its lead over the runner-up, before
         * we call it found. Tune these on real bottles.
         */
        private const val STABLE_VOTES = 3
        private const val STABLE_LEAD = 2
        private const val THROTTLE_MS = 250L
        private const val STALL_AFTER_MS = 2_500L

        private val NON_LETTERS = Regex("""[^\p{L}]+""")

        // MARK: Pulling codes out of text

        /** NDCs written on a label: 4-4-2, 5-3-2 or 5-4-1 with hyphens. */
        fun ndcs(text: String): List<String> =
            matches("""\b\d{4,5}-\d{3,4}-\d{1,2}\b""", text)

        /** "500 MG", "12.5/1000 mg", "0.05%", "100 MCG". Normalised to "500 mg". */
        fun strengths(text: String): List<String> =
            matches(
                """(?i)\b(\d+(?:\.\d+)?(?:\s?/\s?\d+(?:\.\d+)?)?)\s?(mg|mcg|g|ml|%|meq|units?|iu)(?![a-z])""",
                text,
            )
                .map { it.lowercase(Locale.US).replace(Regex("""\s+"""), "") }
                // Put a single space before the unit: "500mg" -> "500 mg".
                .map { it.replace(Regex("""(\d)([a-z%]+)$"""), "$1 $2") }

        /**
         * "LOT 17232088", "Lot#: AC-016633", "LOT: J4H077" — and, since boxes
         * often stamp the lot next to the expiry with no word at all, a code of
         * 5+ characters immediately before or after "EXP …".
         */
        fun lots(text: String): List<String> {
            var found = matches("""(?i)\blot\s*(?:#|no\.?|number|:)?\s*:?\s*([A-Z0-9][A-Z0-9-]{3,})""", text, 1)
            if (found.isEmpty()) {
                found = found +
                    matches("""(?i)\b([A-Z0-9][A-Z0-9-]{4,})\s+EXP\b""", text, 1) +
                    matches(
                        """(?i)\bEXP(?:\.|:|IRES|IRY)?\s*:?\s*[A-Z0-9/-]+\s+(?:LOT\s*:?\s*)?([A-Z0-9][A-Z0-9-]{4,})\b""",
                        text,
                        1,
                    )
            }
            // A lot is never a plain date or a strength.
            return found.filter { !it.contains("/") && !NOT_A_LOT.matches(it) }
        }

        private val NOT_A_LOT = Regex("""^\d{1,4}(MG|MCG|ML)$""")

        /**
         * The lot in a GS1 barcode: application identifier (10). Data Matrix
         * codes on prescription packaging usually carry (01) GTIN, (17) expiry
         * and (10) lot, either bracketed or run together with the lot last.
         */
        fun lotFromBarcode(payload: String): String? {
            Regex("""\(10\)([A-Za-z0-9-]{2,20})""").find(payload)?.let {
                return it.groupValues[1].uppercase(Locale.US)
            }
            // Unbracketed: "01" + 14-digit GTIN, optional "17" + 6-digit expiry, "10" + lot.
            Regex("""^01\d{14}(?:17\d{6})?10""").find(payload)?.let { m ->
                val lot = payload.substring(m.range.last + 1).substringBefore('\u001D')
                return if (lot.isEmpty()) null else lot.uppercase(Locale.US)
            }
            return null
        }

        /**
         * The NDC inside a drug barcode, when the payload is one of the layouts
         * that carry it: a UPC-A starting with 3 (OTC boxes), or a GS1 GTIN-14
         * starting with 003 (prescription packaging). Returned as ten digits
         * with no hyphens; where the labeler/product split falls is worked out
         * later.
         */
        fun ndcFromBarcode(payload: String): String? {
            val digits = payload.filter { it.isDigit() }
            if (digits.length == 12 && digits.startsWith("3")) return digits.drop(1).take(10)
            if (digits.length == 14 && digits.startsWith("003")) return digits.drop(3).take(10)
            // GS1 application identifier form: (01)00312345678906... or 0100312345678906...
            Regex("""^\(?01\)?(\d{14})""").find(payload)?.let { m ->
                return ndcFromBarcode(m.value.filter { it.isDigit() }.drop(2))
            }
            return null
        }

        private fun matches(pattern: String, text: String, group: Int = 0): List<String> =
            Regex(pattern).findAll(text)
                .map { it.groupValues[group].uppercase(Locale.US) }
                .toList()
    }
}

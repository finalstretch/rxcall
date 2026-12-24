package org.finalstretch.rxcall.core

import com.google.gson.annotations.SerializedName
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * A medication the person takes. Stored on device only — see the root
 * `CLAUDE.md`: nothing here is ever transmitted.
 *
 * Ported from the matching-relevant half of `Core/Models.swift`. The cache and
 * seen-recall bookkeeping lands with the `RecallStore` port, where it becomes a
 * Room entity; keeping this a plain data class until then means the matcher and
 * its fixtures don't depend on a database.
 */
data class Medication(
    // Every parameter has a default so Kotlin synthesises a no-arg constructor.
    // Without one, Gson allocates the object unsafely and the defaults below
    // are never applied, which would leave the lists null at runtime.
    val name: String = "",
    /**
     * Generic name when the person picked a brand from the index, so recalls
     * listed under the ingredient are found too.
     */
    val genericName: String? = null,
    /**
     * NDC from the bottle, if entered. Lets a recall be matched with certainty
     * instead of by name.
     */
    val ndc: String? = null,
    /**
     * Lot number from the bottle, if entered. Shown next to a recall's lot list
     * so the person can compare; never parsed or matched automatically.
     */
    val lotNumber: String? = null,
    /** Strength as printed, e.g. "500 mg". Used to rank recalls that mention it. */
    val strength: String? = null,

    val id: String = UUID.randomUUID().toString(),
    val addedAt: Long = System.currentTimeMillis(),

    /**
     * The last successful check and what it returned, so the app has something
     * to show offline and can tell a new recall from one already seen. Held on
     * the medication, exactly as SwiftData holds it on iOS.
     */
    val lastCheckedAt: Long? = null,
    val cachedRecalls: List<Recall> = emptyList(),
    val seenRecallNumbers: List<String> = emptyList(),
) {
    fun hasSeen(recall: Recall): Boolean = recall.recallNumber in seenRecallNumbers

    fun markingSeen(recall: Recall): Medication =
        if (hasSeen(recall)) this
        else copy(seenRecallNumbers = seenRecallNumbers + recall.recallNumber)

    /** Names worth searching the recall feed for. */
    val searchTerms: List<String>
        get() {
            val generic = genericName ?: return listOf(name)
            if (generic.lowercase(Locale.US) == name.lowercase(Locale.US)) return listOf(name)
            return listOf(name, generic)
        }
}

/**
 * One record from the openFDA drug enforcement API. Field names mirror the
 * API; see `docs/openfda-notes.md` for what they contain.
 */
data class Recall(
    @SerializedName("recall_number") val recallNumber: String,
    val status: String,
    val classification: String,
    @SerializedName("product_description") val productDescription: String,
    @SerializedName("reason_for_recall") val reasonForRecall: String,
    @SerializedName("code_info") val codeInfo: String? = null,
    @SerializedName("recalling_firm") val recallingFirm: String,
    @SerializedName("recall_initiation_date") val recallInitiationDate: String,
    @SerializedName("report_date") val reportDate: String,
    @SerializedName("distribution_pattern") val distributionPattern: String? = null,
    val openfda: OpenFDA? = null,
) {
    data class OpenFDA(
        @SerializedName("brand_name") val brandName: List<String>? = null,
        @SerializedName("generic_name") val genericName: List<String>? = null,
        @SerializedName("product_ndc") val productNdc: List<String>? = null,
    )

    val id: String get() = recallNumber

    /** FDA classification, in words a person can act on. */
    val classificationSummary: Summary
        get() = when (classification) {
            "Class I" -> Summary(
                "Most serious",
                "The FDA says using this product could cause serious health problems. Contact your pharmacist today.",
            )
            "Class II" -> Summary(
                "Moderate",
                "The FDA says this product might cause a temporary or treatable problem, or that serious harm is unlikely.",
            )
            "Class III" -> Summary(
                "Least serious",
                "The FDA says this product is unlikely to cause any health problem; it usually violates a labeling or manufacturing rule.",
            )
            else -> Summary(
                "Not yet classified",
                "The FDA hasn't decided how serious this recall is yet.",
            )
        }

    data class Summary(val title: String, val detail: String)

    /** True when the recall covers every lot, so there's nothing on the bottle to compare. */
    val appliesToAllLots: Boolean
        get() = codeInfo?.contains("all lots", ignoreCase = true) == true

    /** Injectables, IV bags and the like — products a person is unlikely to have at home. */
    val looksLikeHospitalProduct: Boolean
        get() = HOSPITAL_PRODUCT.containsMatchIn(productDescription)

    /**
     * Every NDC we can find: the structured field plus anything written into
     * the description. Returned in product form (labeler-product, no package
     * segment) for comparison.
     *
     * **This reads `openfda.product_ndc`, and the shipped iOS build does not.**
     * `Recall.OpenFDA` declares its fields in camelCase with no `CodingKeys`, so
     * the snake_case the API sends never decodes and the structured field is
     * always nil there. Android implements the correct behaviour per
     * `shared/PARITY.md`; the divergence is asserted, by name, in
     * `RecallMatcherFixtureTest`.
     */
    val allNdcs: Set<String>
        get() {
            val found = (openfda?.productNdc ?: emptyList()).toMutableSet()
            for (match in NDC_IN_TEXT.findAll(productDescription)) {
                found.add(match.groupValues[1])
            }
            return found
        }

    val initiationDate: LocalDate? get() = parseDate(recallInitiationDate)
    val reportedDate: LocalDate? get() = parseDate(reportDate)

    /** Class I = 0 … unclassified = 3, for sorting most serious first. */
    val severityRank: Int
        get() = when (classification) {
            "Class I" -> 0
            "Class II" -> 1
            "Class III" -> 2
            else -> 3
        }

    private companion object {
        val HOSPITAL_PRODUCT = Regex(
            """injection|vial|infusion|\bbag\b|syringe|\bIV\b|intravenous""",
            RegexOption.IGNORE_CASE,
        )

        /** Group 1 is the labeler-product pair; the package segment is dropped. */
        val NDC_IN_TEXT = Regex("""\b(\d{4,5}-\d{3,4})-\d{1,2}\b""")

        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US)

        fun parseDate(raw: String): LocalDate? =
            try {
                LocalDate.parse(raw, DATE_FORMAT)
            } catch (_: java.time.format.DateTimeParseException) {
                null
            }
    }
}

/** How confident we are that a recall applies to what the person has. */
enum class MatchConfidence {
    /** The drug name appears in the recall. The person needs to check the lot number. */
    NAME,

    /** The NDC the person entered from their bottle matches the recall. */
    NDC;

    val label: String
        get() = when (this) {
            NDC -> "Matches your bottle"
            NAME -> "Possible match — check your lot number"
        }
}

data class RecallMatch(
    val recall: Recall,
    val confidence: MatchConfidence,
    /** The recall text mentions the strength on the person's bottle. */
    val mentionsStrength: Boolean = false,
) {
    val id: String get() = recall.id
}

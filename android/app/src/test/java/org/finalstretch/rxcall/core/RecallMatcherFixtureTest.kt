package org.finalstretch.rxcall.core

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Asserts the Kotlin matcher against orderings recorded from the running iOS
 * app. `tools/record_fixtures.sh` ran the real Swift `RecallMatcher` over these
 * exact medications and recalls and wrote down what came back, so "it looks
 * equivalent" is not the bar. A failure here means the two apps would put a
 * different recall at the top of the same person's screen.
 *
 * These expectations were re-recorded after `openfda.product_ndc` was fixed on
 * iOS, so there is nothing left for the two platforms to disagree about. The
 * declared-divergence machinery this test used to carry is gone with the bug.
 */
class RecallMatcherFixtureTest {

    private val sharedDir = File("../shared")
    private val gson = Gson()

    @Test
    fun `every matching fixture produces the ordering iOS produced`() {
        val fixtures = File(sharedDir, "fixtures/matching")
            .listFiles { f -> f.extension == "json" }
            ?.sortedBy { it.name }
            .orEmpty()

        assertTrue("no fixtures found under shared/fixtures/matching", fixtures.isNotEmpty())

        for (file in fixtures) {
            val fixture = gson.fromJson(file.readText(), JsonObject::class.java)
            val name = fixture.get("name").asString
            val input = fixture.getAsJsonObject("input")

            val medication = gson.fromJson(input.getAsJsonObject("medication"), Medication::class.java)
            val recalls: List<Recall> = gson.fromJson(
                input.getAsJsonArray("recalls"),
                object : TypeToken<List<Recall>>() {}.type,
            )

            val expected = fixture.getAsJsonArray("expected")
            assertTrue("$name: fixture has no expectations — was it recorded?", expected.size() > 0)

            val actual = RecallMatcher.matches(medication, recalls)

            assertEquals(
                "$name: recalls came back in a different order",
                expected.map { it.asJsonObject.get("recallNumber").asString },
                actual.map { it.recall.recallNumber },
            )

            for ((i, want) in expected.withIndex()) {
                val row = want.asJsonObject
                val recallNumber = row.get("recallNumber").asString
                val got = actual[i]

                assertEquals(
                    "$name / $recallNumber: mentionsStrength",
                    row.get("mentionsStrength").asBoolean,
                    got.mentionsStrength,
                )
                assertEquals(
                    "$name / $recallNumber: confidence",
                    row.get("confidence").asString,
                    got.confidence.recorded,
                )
            }
        }
    }

    @Test
    fun `an NDC read as ten bare digits tries all three FDA layouts`() {
        // A barcode gives no hyphens, and 4-4-2, 5-3-2 and 5-4-1 are all legal.
        assertEquals(
            setOf("6846-2521", "68462-521", "68462-5219"),
            RecallMatcher.candidateNdcs("6846252190"),
        )
    }

    @Test
    fun `a typed NDC keeps the split the person wrote`() {
        assertEquals(setOf("68462-521"), RecallMatcher.candidateNdcs("68462-521-90"))
        assertEquals(setOf("0054-0017"), RecallMatcher.candidateNdcs("0054-0017-25"))
    }

    @Test
    fun `strength comparison ignores case and spacing`() {
        val normalized = RecallMatcher.normalizeStrength("500 MG")
        assertEquals(normalized, RecallMatcher.normalizeStrength("500mg"))
        assertEquals(normalized, RecallMatcher.normalizeStrength(" 500  mg "))
    }

    @Test
    fun `a blank strength does not claim every recall names it`() {
        // Swift's String.contains("") is false and Kotlin's is true, so without
        // a guard someone who typed a space would see every recall flagged as
        // naming their strength.
        val recalls: List<Recall> = gson.fromJson(
            gson.fromJson(
                File(sharedDir, "fixtures/matching/plain-name-sorts-newest-first.json").readText(),
                JsonObject::class.java,
            ).getAsJsonObject("input").getAsJsonArray("recalls"),
            object : TypeToken<List<Recall>>() {}.type,
        )

        val matches = RecallMatcher.matches(Medication(name = "Alprazolam", strength = " "), recalls)
        assertTrue(matches.isNotEmpty())
        assertTrue(
            "a whitespace-only strength should match nothing",
            matches.none { it.mentionsStrength },
        )
    }

    /** The spelling the fixtures use for a confidence grade. */
    private val MatchConfidence.recorded: String
        get() = when (this) {
            MatchConfidence.NDC -> "ndc"
            MatchConfidence.NAME -> "name"
        }
}

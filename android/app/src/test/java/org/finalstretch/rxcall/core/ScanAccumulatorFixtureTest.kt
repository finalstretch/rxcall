package org.finalstretch.rxcall.core

import com.google.gson.Gson
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Asserts the Kotlin scanner against what the running iOS app produced for the
 * same frames. These are the hardest fixtures to satisfy by eye: the vote
 * counts fall out of every ranking rule in `DrugIndex` as well as the weights
 * in `ScanAccumulator`, so a quiet difference in either shows up here as a
 * number that doesn't match.
 */
class ScanAccumulatorFixtureTest {

    private val sharedDir = File("../shared")
    private val gson = Gson()

    private val index = DrugIndex.fromJson(File(sharedDir, "data/drug-index.json").readText())

    @Test
    fun `the index loaded`() {
        // Guards every other assertion here: an empty index votes for nothing
        // and would make the scanning tests pass by finding nothing to compare.
        assertTrue("drug-index.json did not parse", index.entries.size > 1_000)
    }

    @Test
    fun `every scanning fixture votes the way iOS voted`() {
        val fixtures = File(sharedDir, "fixtures/scanning")
            .listFiles { f -> f.extension == "json" }
            ?.sortedBy { it.name }
            .orEmpty()

        assertTrue("no fixtures found under shared/fixtures/scanning", fixtures.isNotEmpty())

        for (file in fixtures) {
            val fixture = gson.fromJson(file.readText(), JsonObject::class.java)
            val name = fixture.get("name").asString
            val expected = fixture.getAsJsonObject("expected")
            val frames = fixture.getAsJsonObject("input").getAsJsonArray("frames")

            assertTrue("$name: fixture has no frames", frames.size() > 0)

            // Frames arriving within 250 ms of each other are dropped by
            // design, so step the clock past the throttle rather than sleep.
            var clock = 1_000L
            val scanner = ScanAccumulator(index) { clock }

            var stableAtFrame: Int? = null
            for ((i, frame) in frames.withIndex()) {
                val obj = frame.asJsonObject
                scanner.ingest(
                    textLines = obj.getAsJsonArray("text").map { it.asString },
                    barcodes = obj.getAsJsonArray("barcodes").map { it.asString },
                )
                if (stableAtFrame == null && scanner.isStable) stableAtFrame = i + 1
                clock += 300
            }

            assertEquals("$name: framesSeen", expected.get("framesSeen").asInt, scanner.framesSeen)
            assertEquals("$name: leader", expected.get("leader").asStringOrNull(), scanner.leader?.displayName)
            assertEquals("$name: ndc", expected.get("ndc").asStringOrNull(), scanner.ndc)
            assertEquals("$name: lotNumber", expected.get("lotNumber").asStringOrNull(), scanner.lotNumber)
            assertEquals("$name: strength", expected.get("strength").asStringOrNull(), scanner.strength)
            assertEquals(
                "$name: the frame it settled on a drug",
                expected.get("stableAtFrame").asStringOrNull()?.toInt()
                    ?: expected.get("stableAtFrame").let { if (it.isJsonNull) null else it.asInt },
                stableAtFrame,
            )

            val wantCandidates = expected.getAsJsonArray("candidates").map {
                val c = it.asJsonObject
                Triple(c.get("name").asString, c.get("votes").asInt, c.get("frames").asInt)
            }
            assertEquals(
                "$name: candidates, in order, with their votes and frame counts",
                wantCandidates,
                scanner.candidates.map { Triple(it.entry.displayName, it.votes, it.frames) },
            )
        }
    }

    @Test
    fun `a frame arriving inside the throttle window is dropped`() {
        var clock = 1_000L
        val scanner = ScanAccumulator(index) { clock }
        scanner.ingest(listOf("METFORMIN"))
        clock += 100
        scanner.ingest(listOf("METFORMIN"))
        assertEquals(1, scanner.framesSeen)
        clock += 300
        scanner.ingest(listOf("METFORMIN"))
        assertEquals(2, scanner.framesSeen)
    }

    @Test
    fun `an NDC comes out of a GS1 barcode in all three payload shapes`() {
        // UPC-A: drop the leading 3, the remaining ten digits are the NDC.
        assertEquals("1234567890", ScanAccumulator.ndcFromBarcode("312345678901"))
        assertEquals("1234567890", ScanAccumulator.ndcFromBarcode("00312345678901")) // GTIN-14
        assertEquals("1234567890", ScanAccumulator.ndcFromBarcode("(01)00312345678901")) // AI form
        assertNull(ScanAccumulator.ndcFromBarcode("hello"))
    }

    @Test
    fun `a lot comes out of a GS1 barcode either bracketed or run together`() {
        assertEquals("A4B291", ScanAccumulator.lotFromBarcode("(01)00312345678901(10)a4b291"))
        assertEquals("A4B291", ScanAccumulator.lotFromBarcode("010031234567890117270831" + "10A4B291"))
        assertNull(ScanAccumulator.lotFromBarcode("nothing here"))
    }

    @Test
    fun `a strength is normalised the same way whatever the label does`() {
        assertEquals(listOf("500 mg"), ScanAccumulator.strengths("500MG"))
        assertEquals(listOf("500 mg"), ScanAccumulator.strengths("500 mg"))
        assertEquals(listOf("1 %"), ScanAccumulator.strengths("1%"))
    }

    @Test
    fun `a short generic name does not match an ordinary label word`() {
        // Not pinned by a recorded fixture — neither scanning fixture contains
        // a word like this, so removing the rule from DrugIndex leaves them
        // green. Written to hold the Kotlin side while that gap exists; see
        // shared/PARITY.md.
        //
        // The index carries malformed records whose whole generic name is an
        // ordinary word: "cough", "bloom", "ollm". Requiring six characters
        // keeps them off a cough syrup label. It costs real short generics
        // too — zinc, urea, senna and mesna are all suppressed by the same
        // rule — which is iOS's tradeoff, matched here deliberately.
        val hits = index.matches("COUGH SYRUP\n118 ML").map { it.displayName.lowercase(Locale.US) }
        assertTrue("\"cough\" should not be offered as a drug, got $hits", "cough" !in hits)
    }

    @Test
    fun `a date is not mistaken for a lot number`() {
        assertEquals(emptyList<String>(), ScanAccumulator.lots("EXP 08/2027"))
    }

    private fun com.google.gson.JsonElement.asStringOrNull(): String? =
        if (isJsonNull) null else if (asJsonPrimitive.isString) asString else null
}

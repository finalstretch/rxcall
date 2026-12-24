package org.finalstretch.rxcall.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.finalstretch.rxcall.data.MedicationStore

/**
 * The medication list and its recall results, shared by every screen so a check
 * started from one shows on the others. The last successful result for each
 * medication is cached on the medication itself, so there's something to show
 * offline and new recalls can be told from ones already seen.
 *
 * Ported from `ios/Rxcall/Rxcall/Core/RecallStore.swift`. The matching it
 * reports comes from `RecallMatcher`, which the fixtures pin; this holds state
 * and decides when to fetch.
 */
class RecallStore(
    private val store: MedicationStore,
    private val client: OpenFDAClient = OpenFDAClient(),
) {
    var medications by mutableStateOf(store.load())
        private set

    var checking by mutableStateOf<Set<String>>(emptySet())
        private set

    var errorMessage by mutableStateOf<String?>(null)

    val isCheckingAny: Boolean get() = checking.isNotEmpty()

    fun add(medication: Medication) {
        medications = medications + medication
        persist()
    }

    fun remove(medication: Medication) {
        medications = medications.filterNot { it.id == medication.id }
        persist()
    }

    fun find(id: String): Medication? = medications.firstOrNull { it.id == id }

    /** Null means never checked, which reads differently from "no recalls". */
    fun matches(medication: Medication): List<RecallMatch>? {
        if (medication.lastCheckedAt == null) return null
        return RecallMatcher.matches(medication, medication.cachedRecalls)
    }

    fun unseenCount(medication: Medication): Int =
        matches(medication).orEmpty().count { !medication.hasSeen(it.recall) }

    fun isChecking(medication: Medication): Boolean = medication.id in checking

    /** Most recent check across every medication, for the list footer. */
    fun lastChecked(): Long? = medications.mapNotNull { it.lastCheckedAt }.maxOrNull()

    suspend fun check(medication: Medication) {
        checking = checking + medication.id
        try {
            val recalls = withContext(Dispatchers.IO) { client.ongoingRecalls(medication) }
            replace(medication.id) {
                it.copy(cachedRecalls = recalls, lastCheckedAt = System.currentTimeMillis())
            }
        } catch (_: Exception) {
            errorMessage = if (medication.lastCheckedAt == null) {
                "Couldn't reach the FDA's recall service. Check your connection and try again."
            } else {
                "Couldn't reach the FDA's recall service. Showing the results from the last check."
            }
        } finally {
            checking = checking - medication.id
        }
    }

    suspend fun checkAll() {
        for (medication in medications) {
            check(medication)
            if (errorMessage != null) return
        }
    }

    fun markSeen(match: RecallMatch, medication: Medication) {
        replace(medication.id) { it.markingSeen(match.recall) }
    }

    private fun replace(id: String, change: (Medication) -> Medication) {
        medications = medications.map { if (it.id == id) change(it) else it }
        persist()
    }

    private fun persist() = store.save(medications)
}

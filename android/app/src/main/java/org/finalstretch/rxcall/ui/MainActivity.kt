package org.finalstretch.rxcall.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.finalstretch.rxcall.core.DrugIndex
import org.finalstretch.rxcall.core.RecallGlossary
import org.finalstretch.rxcall.core.RecallStore
import org.finalstretch.rxcall.data.MedicationStore
import java.io.File

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val glossary = RecallGlossary.fromJson(asset("glossary.json"))
        val index = DrugIndex.fromJson(asset("drug-index.json"))
        val store = RecallStore(MedicationStore(File(filesDir, "medications.json")))

        setContent {
            MaterialTheme {
                Surface { Rxcall(store, index, glossary) }
            }
        }
    }

    private fun asset(name: String) =
        assets.open(name).bufferedReader().use { it.readText() }
}

/**
 * Four screens and the system back gesture. A nav graph would buy route
 * parsing and deep links that nothing here needs yet; when notifications land
 * and a tap has to open one recall, that's the point to reach for one.
 */
@Composable
private fun Rxcall(store: RecallStore, index: DrugIndex, glossary: RecallGlossary) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }

    BackHandler(enabled = screen != Screen.Home) {
        screen = when (val current = screen) {
            is Screen.Recall -> Screen.Detail(current.medicationId)
            else -> Screen.Home
        }
    }

    when (val current = screen) {
        Screen.Home -> HomeScreen(
            store = store,
            onAdd = { screen = Screen.Add },
            onOpen = { screen = Screen.Detail(it.id) },
        )

        Screen.Add -> AddMedicationScreen(
            index = index,
            onBack = { screen = Screen.Home },
            onSave = { store.add(it); screen = Screen.Home },
        )

        is Screen.Detail -> {
            // The medication can vanish underneath this screen if it was
            // deleted, so resolve it every recomposition rather than holding it.
            val medication = store.find(current.medicationId)
            if (medication == null) {
                screen = Screen.Home
            } else {
                MedicationDetailScreen(
                    store = store,
                    medication = medication,
                    onBack = { screen = Screen.Home },
                    onOpenRecall = {
                        store.markSeen(it, medication)
                        screen = Screen.Recall(medication.id, it.recall.recallNumber)
                    },
                    onDelete = { store.remove(medication); screen = Screen.Home },
                )
            }
        }

        is Screen.Recall -> {
            val medication = store.find(current.medicationId)
            val match = medication
                ?.let { store.matches(it) }
                ?.firstOrNull { it.recall.recallNumber == current.recallNumber }
            if (match == null) {
                screen = Screen.Home
            } else {
                RecallDetailScreen(
                    match = match,
                    glossary = glossary,
                    onBack = { screen = Screen.Detail(current.medicationId) },
                )
            }
        }
    }
}

package org.finalstretch.rxcall.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.finalstretch.rxcall.core.DrugEntry
import org.finalstretch.rxcall.core.DrugIndex
import org.finalstretch.rxcall.core.MatchConfidence
import org.finalstretch.rxcall.core.Medication
import org.finalstretch.rxcall.core.RecallGlossary
import org.finalstretch.rxcall.core.RecallMatch
import org.finalstretch.rxcall.core.RecallStore
import java.text.DateFormat
import java.util.Date

/** Where the app is. Four screens, so a sealed class beats a nav graph. */
sealed interface Screen {
    data object Home : Screen
    data object Add : Screen
    data class Detail(val medicationId: String) : Screen
    data class Recall(val medicationId: String, val recallNumber: String) : Screen
}

// MARK: - Home

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    store: RecallStore,
    onAdd: () -> Unit,
    onOpen: (Medication) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(store.errorMessage) {
        store.errorMessage?.let {
            snackbar.showSnackbar(it)
            store.errorMessage = null
        }
    }

    val empty = store.medications.isEmpty()

    Scaffold(
        topBar = { TopAppBar(title = { Text("Rxcall") }) },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (!empty) {
                FloatingActionButton(onClick = onAdd) {
                    Icon(Icons.Default.Add, contentDescription = "Add medication")
                }
            }
        },
        // As the bottomBar rather than loose content, so Scaffold keeps the
        // add button clear of it instead of floating one on top of the other.
        bottomBar = {
            if (!empty) {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = { scope.launch { store.checkAll() } },
                        enabled = !store.isCheckingAny,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 88.dp, top = 12.dp, bottom = 12.dp),
                    ) {
                        if (store.isCheckingAny) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Check for recalls")
                        }
                    }
                }
            }
        },
    ) { padding ->
        if (empty) {
            EmptyState(Modifier.padding(padding), onAdd)
            return@Scaffold
        }

        LazyColumn(Modifier.padding(padding)) {
            items(store.medications, key = { it.id }) { medication ->
                MedicationRow(store, medication) { onOpen(medication) }
                HorizontalDivider()
            }
            item { Footer(store) }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier, onAdd: () -> Unit) {
    Column(
        modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No medications yet", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "Add what you take and Rxcall will check the U.S. FDA's recall list for it. " +
                "Your list stays on this phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAdd) { Text("Add a medication") }
    }
}

@Composable
private fun MedicationRow(store: RecallStore, medication: Medication, onClick: () -> Unit) {
    val matches = store.matches(medication)
    val unseen = store.unseenCount(medication)
    val status = statusFor(matches)

    ListItem(
        headlineContent = { Text(medication.name, fontWeight = FontWeight.SemiBold) },
        supportingContent = {
            Column {
                medication.genericName
                    ?.takeIf { !it.equals(medication.name, ignoreCase = true) }
                    ?.let { Text(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        status.text,
                        color = if (status.warn) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (status.warn) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    if (unseen > 0) {
                        Text(
                            "  ·  $unseen new",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        },
        trailingContent = {
            if (store.isChecking(medication)) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/**
 * The one-line status. Never colour alone — the words carry it, because
 * "no colour-only signalling" is a project rule and TalkBack reads text.
 */
private fun statusFor(matches: List<RecallMatch>?): Status = when {
    matches == null -> Status("Not checked yet", warn = false)
    matches.isEmpty() -> Status("No ongoing recalls", warn = false)
    matches.any { it.confidence == MatchConfidence.NDC } ->
        Status("Recall matches your bottle", warn = true)
    else -> {
        val n = matches.size
        Status("$n possible ${if (n == 1) "match" else "matches"} — check lot numbers", warn = true)
    }
}

private class Status(val text: String, val warn: Boolean)

@Composable
private fun Footer(store: RecallStore) {
    Column(Modifier.padding(16.dp)) {
        store.lastChecked()?.let {
            Text(
                "Last checked ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            "Not medical advice. Talk to your pharmacist before changing any medication.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// MARK: - Add

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddMedicationScreen(index: DrugIndex, onBack: () -> Unit, onSave: (Medication) -> Unit) {
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<DrugEntry?>(null) }
    var ndc by remember { mutableStateOf("") }
    var strength by remember { mutableStateOf("") }

    val suggestions = remember(query, picked) {
        if (picked != null) emptyList() else index.suggestions(query)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add medication") },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; picked = null },
                label = { Text("Name on the bottle") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )

            for (entry in suggestions) {
                ListItem(
                    headlineContent = { Text(entry.displayName) },
                    supportingContent = entry.subtitle?.let { { Text(it) } },
                    modifier = Modifier.clickable {
                        picked = entry
                        query = entry.displayName
                    },
                )
                HorizontalDivider()
            }

            Spacer(Modifier.height(16.dp))
            Text("From the bottle — optional", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = strength,
                onValueChange = { strength = it },
                label = { Text("Strength") },
                placeholder = { Text("500 mg") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ndc,
                onValueChange = { ndc = it },
                label = { Text("NDC") },
                placeholder = { Text("58151-505-60") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "With the NDC, Rxcall can tell you a recall definitely covers your bottle " +
                    "rather than possibly. It's printed by the barcode.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    val entry = picked
                    onSave(
                        Medication(
                            name = entry?.displayName ?: query.trim(),
                            genericName = entry?.searchTerms?.last(),
                            ndc = ndc.trim().ifEmpty { null },
                            strength = strength.trim().ifEmpty { null },
                        ),
                    )
                },
                enabled = query.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Add") }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// MARK: - Medication detail

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MedicationDetailScreen(
    store: RecallStore,
    medication: Medication,
    onBack: () -> Unit,
    onOpenRecall: (RecallMatch) -> Unit,
    onDelete: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val matches = store.matches(medication)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(medication.name) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Remove medication")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.padding(padding)) {
            item {
                Column(Modifier.padding(16.dp)) {
                    medication.genericName?.let { Labelled("Generic", it) }
                    medication.strength?.let { Labelled("Strength", it) }
                    medication.ndc?.let { Labelled("NDC", it) }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { scope.launch { store.check(medication) } },
                        enabled = !store.isChecking(medication),
                    ) { Text(if (matches == null) "Check for recalls" else "Check again") }
                }
                HorizontalDivider()
            }

            when {
                matches == null -> item { Note("Not checked yet.") }
                matches.isEmpty() -> item {
                    Note(
                        "No ongoing recalls. Rxcall only sees the FDA's recall list, so this " +
                            "means the FDA hasn't recalled it — not that no one has.",
                    )
                }
                else -> items(matches, key = { it.recall.recallNumber }) { match ->
                    RecallRow(match, seen = medication.hasSeen(match.recall)) { onOpenRecall(match) }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun RecallRow(match: RecallMatch, seen: Boolean, onClick: () -> Unit) {
    ListItem(
        overlineContent = {
            Text(
                match.confidence.label,
                fontWeight = FontWeight.SemiBold,
                color = if (match.confidence == MatchConfidence.NDC) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        headlineContent = { Text(match.recall.productDescription) },
        supportingContent = {
            Text(
                "${match.recall.classificationSummary.title} · ${match.recall.recallNumber}" +
                    if (seen) "" else " · New",
            )
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

// MARK: - Recall detail

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecallDetailScreen(
    match: RecallMatch,
    glossary: RecallGlossary,
    onBack: () -> Unit,
) {
    val recall = match.recall

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Recall") },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(match.confidence.label, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            Text(recall.productDescription, style = MaterialTheme.typography.bodyLarge)

            Section("Why it was recalled")
            Text(recall.reasonForRecall, style = MaterialTheme.typography.bodyMedium)
            glossary.explanation(recall.reasonForRecall)?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Section("How serious the FDA says it is")
            Text(recall.classificationSummary.title, fontWeight = FontWeight.SemiBold)
            Text(recall.classificationSummary.detail, style = MaterialTheme.typography.bodyMedium)

            Section("What to do")
            Text(glossary.whatToDo(recall.classification), style = MaterialTheme.typography.bodyMedium)

            recall.codeInfo?.let {
                Section("Lot numbers")
                Text(it, style = MaterialTheme.typography.bodySmall)
            }

            Section("From the FDA")
            Labelled("Recall number", recall.recallNumber)
            Labelled("Recalling firm", recall.recallingFirm)
            Spacer(Modifier.height(24.dp))
        }
    }
}

// MARK: - Small shared pieces

@Composable
private fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(24.dp))
    Text(title, style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun Labelled(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text("$label  ", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Note(text: String) {
    Box(Modifier.padding(16.dp)) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

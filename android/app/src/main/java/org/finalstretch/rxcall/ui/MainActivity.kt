package org.finalstretch.rxcall.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.finalstretch.rxcall.core.MatchConfidence
import org.finalstretch.rxcall.core.Medication
import org.finalstretch.rxcall.core.OpenFDAClient
import org.finalstretch.rxcall.core.RecallMatch
import org.finalstretch.rxcall.core.RecallMatcher

/**
 * Still a placeholder — Material 3 screens come once `RecallStore` is across.
 * What it does now is run the ported Core end to end on a real device: fetch
 * live recalls from openFDA and grade them with `RecallMatcher`, so the
 * matching can be seen working rather than only asserted in a JVM test.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface { CoreCheck() } } }
    }
}

@Composable
private fun CoreCheck() {
    // The recall that found the openfda.product_ndc bug: this NDC appears only
    // in the structured field, never in the product description.
    val medication = remember {
        Medication(
            name = "Xanax XR",
            genericName = "alprazolam",
            ndc = "58151-505-60",
            strength = "3 mg",
        )
    }

    var matches by remember { mutableStateOf<List<RecallMatch>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            val recalls = withContext(Dispatchers.IO) {
                OpenFDAClient().ongoingRecalls(medication)
            }
            matches = RecallMatcher.matches(medication, recalls)
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    Column(
        Modifier
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(medication.name, style = MaterialTheme.typography.headlineMedium)
        Text(
            "NDC ${medication.ndc} · ${medication.strength}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))

        when {
            error != null -> Text("Couldn't check: $error")
            matches == null -> Text("Checking the FDA's recall list…")
            matches!!.isEmpty() -> Text("No ongoing recalls.")
            else -> LazyColumn {
                items(matches!!) { match ->
                    MatchRow(match)
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun MatchRow(match: RecallMatch) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(
            match.confidence.label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = if (match.confidence == MatchConfidence.NDC) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Text(
            match.recall.productDescription.take(110),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "${match.recall.classificationSummary.title} · ${match.recall.recallNumber}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

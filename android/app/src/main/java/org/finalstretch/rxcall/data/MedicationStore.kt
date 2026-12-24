package org.finalstretch.rxcall.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.finalstretch.rxcall.core.Medication
import java.io.File

/**
 * The medication list, on this device and nowhere else.
 *
 * A JSON file in the app's private storage. iOS uses SwiftData and
 * `shared/PARITY.md` says Android will use Room; this is deliberately simpler
 * until the shape of what's stored settles, and it sits behind a narrow enough
 * interface that swapping it costs one file. What matters for the privacy
 * promise is the same either way: the file never leaves the phone, and nothing
 * here talks to a network.
 */
class MedicationStore(private val file: File) {

    private val gson = Gson()

    fun load(): List<Medication> {
        if (!file.exists()) return emptyList()
        return try {
            gson.fromJson(file.readText(), object : TypeToken<List<Medication>>() {}.type)
                ?: emptyList()
        } catch (_: Exception) {
            // A corrupt file shouldn't brick the app. An empty list means the
            // person re-adds what they take, which is recoverable; a crash loop
            // is not.
            emptyList()
        }
    }

    fun save(medications: List<Medication>) {
        file.writeText(gson.toJson(medications))
    }
}

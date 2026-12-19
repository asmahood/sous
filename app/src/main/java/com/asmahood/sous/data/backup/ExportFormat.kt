package com.asmahood.sous.data.backup

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.asmahood.sous.engine.model.InstantSerializer
import java.io.File
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The export file: a zip holding
 * - [DATA_JSON]: every table and setting, pretty-printed (an [ExportDocument]); the only part an
 *   import reads;
 * - [RECIPES_DIR]`<slug>.md`: one readable Markdown file per recipe, for people only, never read
 *   back (see `RecipeMarkdown` in the engine);
 * - [PHOTOS_DIR]`<file>`: each photo a recipe's `photo_path` points at.
 */
object ExportFormat {
    /** Version of this file layout; a reader rejects a file with a higher one. */
    const val FORMAT_VERSION = 1

    const val DATA_JSON = "data.json"
    const val RECIPES_DIR = "recipes/"
    const val PHOTOS_DIR = "photos/"

    /** Pretty-printed, every column in every row (nulls too), and strict about unknown keys. */
    val json = Json {
        prettyPrint = true
        explicitNulls = true
        encodeDefaults = true
    }

    /** Reads only the header, ignoring everything else, so a newer file can be recognised. */
    private val headerJson = Json { ignoreUnknownKeys = true }

    fun encode(document: ExportDocument): String = json.encodeToString(ExportDocument.serializer(), document)

    /** The whole document; throws `SerializationException` (an `IllegalArgumentException`) if it isn't one. */
    fun decode(text: String): ExportDocument = json.decodeFromString(ExportDocument.serializer(), text)

    /**
     * Just the header of [text], whatever else it holds: check [ExportHeader.formatVersion] and
     * [ExportHeader.databaseVersion] before [decode], so a file from a newer Sous is reported as
     * newer rather than as damaged.
     */
    fun readHeader(text: String): ExportHeader = headerJson.decodeFromString(ExportHeader.serializer(), text)

    /** The zip entry for the Markdown file of the recipe with [slug]. */
    fun recipeEntry(slug: String): String = "$RECIPES_DIR$slug.md"

    /** The zip entry for the photo stored at [photoPath] (the absolute path in the database). */
    fun photoEntry(photoPath: String): String = PHOTOS_DIR + File(photoPath).name

    /**
     * The file name in a photo's zip [entry]. Throws [IllegalArgumentException] if [entry] isn't
     * directly in [PHOTOS_DIR], so a crafted file can't write outside the photos directory.
     */
    fun photoFileName(entry: String): String {
        require(entry.startsWith(PHOTOS_DIR)) { "Not a photo entry: $entry" }
        val name = entry.removePrefix(PHOTOS_DIR)
        require(name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\\' !in name) {
            "Not a photo entry: $entry"
        }
        return name
    }
}

/** What an export says about itself; the start of [ExportDocument]. */
@Serializable
data class ExportHeader(
    @SerialName("formatVersion") val formatVersion: Int,
    /** The Sous version name that wrote the file, for people; nothing reads it. */
    @SerialName("appVersion") val appVersion: String,
    /** The `SousDatabase` schema version the rows come from. */
    @SerialName("databaseVersion") val databaseVersion: Int,
    @Serializable(with = InstantSerializer::class)
    @SerialName("exportedAt") val exportedAt: Instant,
)

/**
 * Everything in [ExportFormat.DATA_JSON]. App state (the digest, weekly nudge and cook timer
 * stores) isn't exported: it describes this install, not the user's data.
 */
@Serializable
data class ExportDocument(
    @SerialName("formatVersion") val formatVersion: Int = ExportFormat.FORMAT_VERSION,
    @SerialName("appVersion") val appVersion: String,
    @SerialName("databaseVersion") val databaseVersion: Int,
    @Serializable(with = InstantSerializer::class)
    @SerialName("exportedAt") val exportedAt: Instant,
    @SerialName("tables") val tables: ExportTables,
    /** The settings DataStore, by key name. */
    @SerialName("settings") val settings: Map<String, ExportSetting>,
) {
    val header: ExportHeader get() = ExportHeader(formatVersion, appVersion, databaseVersion, exportedAt)
}

/**
 * One settings DataStore value with its type, so it goes back under the same kind of key:
 * `"dinner_portions": { "type": "int", "value": 4 }`. Taken from the stored preferences rather than
 * `Settings`, so keys only some versions know still round-trip.
 */
@Serializable
sealed interface ExportSetting {
    @Serializable @SerialName("int")
    data class IntValue(val value: Int) : ExportSetting

    @Serializable @SerialName("long")
    data class LongValue(val value: Long) : ExportSetting

    @Serializable @SerialName("boolean")
    data class BooleanValue(val value: Boolean) : ExportSetting

    @Serializable @SerialName("float")
    data class FloatValue(val value: Float) : ExportSetting

    @Serializable @SerialName("double")
    data class DoubleValue(val value: Double) : ExportSetting

    @Serializable @SerialName("string")
    data class StringValue(val value: String) : ExportSetting

    /** Sorted, so the same set always writes the same file. */
    @Serializable @SerialName("string_set")
    data class StringSetValue(val value: List<String>) : ExportSetting

    /** Base64. */
    @Serializable @SerialName("bytes")
    data class BytesValue(val value: String) : ExportSetting
}

/** Every stored preference, by key name, sorted by name. */
fun Preferences.toExportSettings(): Map<String, ExportSetting> =
    asMap().entries
        .sortedBy { it.key.name }
        .associate { (key, value) -> key.name to value.toExportSetting(key.name) }

private fun Any.toExportSetting(key: String): ExportSetting = when (this) {
    is Int -> ExportSetting.IntValue(this)
    is Long -> ExportSetting.LongValue(this)
    is Boolean -> ExportSetting.BooleanValue(this)
    is Float -> ExportSetting.FloatValue(this)
    is Double -> ExportSetting.DoubleValue(this)
    is String -> ExportSetting.StringValue(this)
    is Set<*> -> ExportSetting.StringSetValue(map { it as String }.sorted())
    is ByteArray -> ExportSetting.BytesValue(Base64.getEncoder().encodeToString(this))
    else -> error("Setting $key has an unsupported type ${this::class.simpleName}")
}

/** Puts each setting into [preferences] under a key of its type. */
fun Map<String, ExportSetting>.writeTo(preferences: MutablePreferences) {
    for ((name, setting) in this) {
        when (setting) {
            is ExportSetting.IntValue -> preferences[intPreferencesKey(name)] = setting.value
            is ExportSetting.LongValue -> preferences[longPreferencesKey(name)] = setting.value
            is ExportSetting.BooleanValue -> preferences[booleanPreferencesKey(name)] = setting.value
            is ExportSetting.FloatValue -> preferences[floatPreferencesKey(name)] = setting.value
            is ExportSetting.DoubleValue -> preferences[doublePreferencesKey(name)] = setting.value
            is ExportSetting.StringValue -> preferences[stringPreferencesKey(name)] = setting.value
            is ExportSetting.StringSetValue -> preferences[stringSetPreferencesKey(name)] = setting.value.toSet()
            is ExportSetting.BytesValue ->
                preferences[byteArrayPreferencesKey(name)] = Base64.getDecoder().decode(setting.value)
        }
    }
}

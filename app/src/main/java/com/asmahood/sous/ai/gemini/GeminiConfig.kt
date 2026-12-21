package com.asmahood.sous.ai.gemini

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The Firebase values Gemini needs, set up once on the phone (Settings > AI > Gemini > Set up). They
 * are never in the repo or the APK: anything in a public APK can be extracted. Never printed:
 * [toString] is redacted.
 */
@Serializable
data class GeminiConfig(
    /** The Firebase project id ("your-project-id"). */
    val projectId: String,
    /** The Firebase Android app id for this build's package ("1:123:android:abc"). */
    val appId: String,
    /** The project's Android API key. */
    val apiKey: String,
) {
    override fun toString() = "GeminiConfig(<redacted>)"

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        private val PROJECT_ID = Regex("[a-z][a-z0-9-]{4,61}[a-z0-9]")
        private val APP_ID = Regex("\\d+:\\d+:android:[0-9a-f]+")
        private val API_KEY = Regex("[A-Za-z0-9_-]{30,60}")

        /** The values typed in by hand, trimmed and checked; null with the first field that's wrong. */
        fun of(projectId: String, appId: String, apiKey: String): ConfigResult {
            val config = GeminiConfig(projectId.trim(), appId.trim(), apiKey.trim())
            return when {
                !PROJECT_ID.matches(config.projectId) -> ConfigResult.Invalid(ConfigField.PROJECT_ID)
                !APP_ID.matches(config.appId) -> ConfigResult.Invalid(ConfigField.APP_ID)
                !API_KEY.matches(config.apiKey) -> ConfigResult.Invalid(ConfigField.API_KEY)
                else -> ConfigResult.Ok(config)
            }
        }

        /**
         * The values for [packageName] from a google-services.json file: the project id, and the
         * client whose package name matches (its app id and first API key).
         */
        fun fromGoogleServices(text: String, packageName: String): ConfigResult {
            val root = try {
                json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                return ConfigResult.NotGoogleServices
            }
            val projectId = (root["project_info"] as? JsonObject)?.string("project_id")
            val clients = root["client"] as? JsonArray
            if (projectId == null || clients == null) return ConfigResult.NotGoogleServices
            val client = clients.mapNotNull { it as? JsonObject }.firstOrNull { client ->
                val info = client["client_info"] as? JsonObject
                (info?.get("android_client_info") as? JsonObject)?.string("package_name") == packageName
            } ?: return ConfigResult.NoAppForPackage(packageName)
            val appId = (client["client_info"] as? JsonObject)?.string("mobilesdk_app_id")
            val apiKey = (client["api_key"] as? JsonArray)?.firstNotNullOfOrNull { (it as? JsonObject)?.string("current_key") }
            if (appId == null || apiKey == null) return ConfigResult.NotGoogleServices
            return of(projectId, appId, apiKey)
        }

        private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}

/** A field of [GeminiConfig], for saying which one is wrong. */
enum class ConfigField { PROJECT_ID, APP_ID, API_KEY }

/** The outcome of reading Gemini's setup values. */
sealed interface ConfigResult {
    data class Ok(val config: GeminiConfig) : ConfigResult

    /** The file isn't a google-services.json (or is missing its values). */
    data object NotGoogleServices : ConfigResult

    /** The file is for another app: it has no client for [packageName]. */
    data class NoAppForPackage(val packageName: String) : ConfigResult

    /** A typed-in [field] doesn't look right. */
    data class Invalid(val field: ConfigField) : ConfigResult
}

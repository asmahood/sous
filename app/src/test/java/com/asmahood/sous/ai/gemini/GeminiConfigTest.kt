package com.asmahood.sous.ai.gemini

import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class GeminiConfigTest {

    private fun client(pkg: String, appId: String, key: String) = """
        {"client_info": {"mobilesdk_app_id": "$appId", "android_client_info": {"package_name": "$pkg"}},
         "oauth_client": [], "api_key": [{"current_key": "$key"}], "services": {}}
    """.trimIndent()

    private val file = """
        {"project_info": {"project_number": "123456789012", "project_id": "sous-test1", "storage_bucket": "x"},
         "client": [
           ${client("com.asmahood.sous", "1:123456789012:android:aaaa1111", "AIzaReleaseKeyReleaseKeyReleaseKey0001")},
           ${client("com.asmahood.sous.debug", "1:123456789012:android:bbbb2222", "AIzaDebugKeyDebugKeyDebugKeyDebugK0002")}
         ],
         "configuration_version": "1"}
    """.trimIndent()

    @Test
    fun `the client for this package is picked`() {
        assertEquals(
            ConfigResult.Ok(GeminiConfig("sous-test1", "1:123456789012:android:bbbb2222", "AIzaDebugKeyDebugKeyDebugKeyDebugK0002")),
            GeminiConfig.fromGoogleServices(file, "com.asmahood.sous.debug"),
        )
        assertEquals(
            ConfigResult.Ok(GeminiConfig("sous-test1", "1:123456789012:android:aaaa1111", "AIzaReleaseKeyReleaseKeyReleaseKey0001")),
            GeminiConfig.fromGoogleServices(file, "com.asmahood.sous"),
        )
    }

    @Test
    fun `a file without this package says so`() {
        assertEquals(ConfigResult.NoAppForPackage("com.asmahood.sous.check"), GeminiConfig.fromGoogleServices(file, "com.asmahood.sous.check"))
    }

    @Test
    fun `anything else is not a google-services file`() {
        assertEquals(ConfigResult.NotGoogleServices, GeminiConfig.fromGoogleServices("not json", "com.asmahood.sous"))
        assertEquals(ConfigResult.NotGoogleServices, GeminiConfig.fromGoogleServices("""{"recipes": []}""", "com.asmahood.sous"))
        val noKey = """{"project_info": {"project_id": "sous-test1"}, "client": [
            {"client_info": {"mobilesdk_app_id": "1:1:android:ab", "android_client_info": {"package_name": "com.asmahood.sous"}}}]}"""
        assertEquals(ConfigResult.NotGoogleServices, GeminiConfig.fromGoogleServices(noKey, "com.asmahood.sous"))
    }

    @Test
    fun `typed values are trimmed and checked field by field`() {
        assertEquals(
            ConfigResult.Ok(TEST_CONFIG),
            GeminiConfig.of(" ${TEST_CONFIG.projectId} ", "${TEST_CONFIG.appId}\n", TEST_CONFIG.apiKey),
        )
        assertEquals(ConfigResult.Invalid(ConfigField.PROJECT_ID), GeminiConfig.of("Sous Test", TEST_CONFIG.appId, TEST_CONFIG.apiKey))
        assertEquals(ConfigResult.Invalid(ConfigField.APP_ID), GeminiConfig.of(TEST_CONFIG.projectId, "sous", TEST_CONFIG.apiKey))
        assertEquals(ConfigResult.Invalid(ConfigField.API_KEY), GeminiConfig.of(TEST_CONFIG.projectId, TEST_CONFIG.appId, "short"))
    }

    @Test
    fun `the values are never printed`() {
        val printed = TEST_CONFIG.toString()
        assertFalse(printed.contains(TEST_CONFIG.apiKey) || printed.contains(TEST_CONFIG.appId))
    }
}

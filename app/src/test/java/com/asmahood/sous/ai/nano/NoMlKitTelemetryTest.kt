package com.asmahood.sous.ai.nano

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.testing.SousTestRunner
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ML Kit's Gemini Nano library logs usage statistics through datatransport's CCT backend. The
 * manifest removes that backend's registration so the events are dropped before they're queued.
 */
@RunWith(SousTestRunner::class)
class NoMlKitTelemetryTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun mergedManifestRegistersNoDatatransportUploadBackend() {
        val discovery = ComponentName(
            context,
            "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery",
        )
        val metaData = context.packageManager
            .getServiceInfo(discovery, PackageManager.GET_META_DATA)
            .metaData
        val backends = metaData?.keySet().orEmpty().filter { it.startsWith("backend:") }

        assertFalse(
            "datatransport upload backends must not be registered, found $backends",
            backends.isNotEmpty(),
        )
    }
}

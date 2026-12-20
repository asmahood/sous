package com.asmahood.sous.ai.gemini

import android.util.Log
import com.asmahood.sous.ai.chatgpt.SecretCipher
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Gemini's saved setup: its Firebase values and whether the one-time data notice was accepted. */
@Serializable
data class GeminiSetup(
    val config: GeminiConfig,
    /** The notice was accepted ("Turn on"); until then nothing is sent. */
    val accepted: Boolean = false,
)

/**
 * Where Gemini's setup lives: one file under [dir] (the app's no-backup directory), sealed by
 * [cipher]. Auto Backup never copies the no-backup directory and export reads only the database, so
 * the values and the consent stay on this phone and reset together. A file that can't be read is
 * deleted and treated as not set up.
 */
class GeminiStore(private val dir: File, private val cipher: SecretCipher) {

    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun read(): GeminiSetup? {
        val file = File(dir, FILE)
        if (!file.exists()) return null
        return try {
            json.decodeFromString(GeminiSetup.serializer(), String(cipher.decrypt(file.readBytes()), Charsets.UTF_8))
        } catch (e: Exception) {
            Log.w(TAG, "Unreadable setup, deleted: ${e.javaClass.simpleName}")
            file.delete()
            null
        }
    }

    @Synchronized
    fun write(setup: GeminiSetup) {
        dir.mkdirs()
        val file = File(dir, FILE)
        val temp = File(dir, "$FILE.tmp")
        temp.writeBytes(cipher.encrypt(json.encodeToString(GeminiSetup.serializer(), setup).toByteArray(Charsets.UTF_8)))
        if (!temp.renameTo(file)) {
            temp.delete()
            error("couldn't save Gemini's setup")
        }
    }

    @Synchronized
    fun clear() {
        File(dir, FILE).delete()
    }

    private companion object {
        const val TAG = "GeminiStore"
        const val FILE = "setup.bin"
    }
}

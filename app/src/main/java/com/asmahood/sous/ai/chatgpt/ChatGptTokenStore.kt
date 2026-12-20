package com.asmahood.sous.ai.chatgpt

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Encrypts small secrets at rest. Production uses an Android Keystore key; tests a plain JVM key. */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray

    /** Throws when [sealed] can't be decrypted (another key, a corrupt file). */
    fun decrypt(sealed: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a key generated inside the Android Keystore under [alias]: the key never leaves
 * it, and it doesn't travel with a backup or to another phone. Output is the 12-byte IV, then the
 * ciphertext and tag. Each feature uses its own alias (ChatGPT's tokens, Gemini's setup).
 */
class KeystoreCipher(private val alias: String = CHATGPT_ALIAS) : SecretCipher {

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        require(sealed.size > IV_BYTES) { "too short" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        /** ChatGPT's tokens (#346). */
        const val CHATGPT_ALIAS = "sous_chatgpt"

        /** Gemini's setup values (#341). */
        const val GEMINI_ALIAS = "sous_gemini"

        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val KEY_BITS = 256
    }
}

/** The client ChatGPT issued to this install, kept across sign-outs so signing in again reuses it. */
@Serializable
data class ChatGptClient(
    /** Per-install `ext_agent_host_id`. */
    val hostId: String,
    /** The issued `oaiapp_…` client id; null until the first sign-in registers one. */
    val clientId: String? = null,
) {
    override fun toString() = "ChatGptClient(<redacted>, registered=${clientId != null})"
}

/** The signed-in session's tokens. Never printed: [toString] is redacted. */
@Serializable
data class ChatGptSession(
    val accessToken: String,
    val refreshToken: String?,
    val idToken: String?,
    /** Epoch seconds the access token expires at. */
    val expiresAt: Long,
    /** Epoch seconds before which a refresh is refused; 0 when the server didn't say. */
    val earliestRefreshAt: Long = 0,
) {
    override fun toString() = "ChatGptSession(<redacted>)"
}

/**
 * Where ChatGPT's client and session live: two files under [dir] (the app's no-backup directory),
 * each sealed by [cipher]. Auto Backup never copies the no-backup directory and export reads only
 * the database, so neither leaves the phone. A file that can't be read (another phone's key after
 * some copy, a corrupt write) is deleted and treated as absent: signed out.
 */
class ChatGptTokenStore(private val dir: File, private val cipher: SecretCipher) {

    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun client(): ChatGptClient? = read(CLIENT_FILE)?.let { json.decodeFromString(ChatGptClient.serializer(), it) }

    @Synchronized
    fun saveClient(client: ChatGptClient) = write(CLIENT_FILE, json.encodeToString(ChatGptClient.serializer(), client))

    @Synchronized
    fun session(): ChatGptSession? = read(SESSION_FILE)?.let { json.decodeFromString(ChatGptSession.serializer(), it) }

    @Synchronized
    fun saveSession(session: ChatGptSession) = write(SESSION_FILE, json.encodeToString(ChatGptSession.serializer(), session))

    /** Signs out locally: the session goes; the client stays for the next sign-in. */
    @Synchronized
    fun clearSession() {
        File(dir, SESSION_FILE).delete()
    }

    private fun read(name: String): String? {
        val file = File(dir, name)
        if (!file.exists()) return null
        return try {
            String(cipher.decrypt(file.readBytes()), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Unreadable $name, deleted: ${e.javaClass.simpleName}")
            file.delete()
            null
        }
    }

    private fun write(name: String, text: String) {
        dir.mkdirs()
        val file = File(dir, name)
        val temp = File(dir, "$name.tmp")
        temp.writeBytes(cipher.encrypt(text.toByteArray(Charsets.UTF_8)))
        if (!temp.renameTo(file)) {
            temp.delete()
            error("couldn't save $name")
        }
    }

    private companion object {
        const val TAG = "ChatGptTokens"
        const val CLIENT_FILE = "client.bin"
        const val SESSION_FILE = "session.bin"
    }
}

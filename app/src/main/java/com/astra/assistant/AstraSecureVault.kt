package com.astra.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.FileInputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Small encrypted local vault for private ASTRA memory and chat history.
 * AES-256-GCM key is generated and retained by Android Keystore.
 */
object AstraSecureVault {
    private const val KEY_ALIAS = "astra_private_vault_v1"
    private const val STORE_NAME = "astra_private_vault.enc"
    private val lock = Any()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private fun file(context: Context) = AtomicFile(context.getFileStreamPath(STORE_NAME))

    private fun readAll(context: Context): JSONObject {
        val target = file(context)
        if (!target.baseFile.exists()) return JSONObject()
        val bytes = target.openRead().use { it.readBytes() }
        require(bytes.size > 12) { "Encrypted ASTRA vault is incomplete." }
        val iv = bytes.copyOfRange(0, 12)
        val encrypted = bytes.copyOfRange(12, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return JSONObject(String(cipher.doFinal(encrypted), Charsets.UTF_8))
    }

    private fun writeAll(context: Context, data: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(data.toString().toByteArray(Charsets.UTF_8))
        val bytes = cipher.iv + encrypted
        val target = file(context)
        var output = target.startWrite()
        try {
            output.write(bytes)
            target.finishWrite(output)
        } catch (error: Exception) {
            target.failWrite(output)
            throw error
        }
    }

    fun get(context: Context, name: String, legacyPreference: String? = null): String? = synchronized(lock) {
        val data = readAll(context)
        if (data.has(name)) return@synchronized data.optString(name).takeIf { it.isNotEmpty() }
        val prefs = context.getSharedPreferences("astra_online_settings", Context.MODE_PRIVATE)
        val legacy = legacyPreference?.let { prefs.getString(it, null) }
        if (!legacy.isNullOrEmpty()) {
            data.put(name, legacy)
            writeAll(context, data)
            prefs.edit().remove(legacyPreference).apply()
        }
        legacy
    }

    fun put(context: Context, name: String, value: String) = synchronized(lock) {
        val data = readAll(context)
        data.put(name, value)
        writeAll(context, data)
    }

    fun delete(context: Context, name: String) = synchronized(lock) {
        val data = readAll(context)
        data.remove(name)
        if (data.length() == 0) {
            file(context).delete()
        } else {
            writeAll(context, data)
        }
    }
}

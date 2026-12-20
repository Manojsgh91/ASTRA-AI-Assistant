package com.astra.assistant

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object ModelStorage {

    private const val MODEL_NAME = "gemma-4-E2B-it.litertlm"

    suspend fun copyModel(
        context: Context,
        uri: Uri
    ): File = withContext(Dispatchers.IO) {

        val destination = File(context.filesDir, MODEL_NAME)
        val temporary = File(context.filesDir, "$MODEL_NAME.tmp")

        if (destination.exists() && destination.length() > 1_000_000_000L) {
            return@withContext destination
        }

        temporary.delete()

        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw Exception("Cannot open the selected model file.")

            input.use { source ->
                FileOutputStream(temporary).use { output ->
                    source.copyTo(output, bufferSize = 1024 * 1024)
                    output.fd.sync()
                }
            }

            if (temporary.length() < 1_000_000_000L) {
                throw Exception("The selected file is too small to be the Gemma model.")
            }

            if (destination.exists()) {
                destination.delete()
            }

            if (!temporary.renameTo(destination)) {
                throw Exception("Could not save the model in ASTRA storage.")
            }

            destination

        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }
}

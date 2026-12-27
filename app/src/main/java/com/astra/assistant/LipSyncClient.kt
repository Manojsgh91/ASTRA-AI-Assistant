package com.astra.assistant

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/** Uploads speech audio; server selects the approved face clip from the speaker ID. */
object LipSyncClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .callTimeout(16, TimeUnit.MINUTES)
        .build()

    fun generate(
        serviceBaseUrl: String,
        token: String,
        speaker: String,
        audioFile: File,
        cacheDirectory: File
    ): File {
        require(speaker == "ASTRA" || speaker == "NOVA") { "Unknown character speaker." }
        require(audioFile.isFile && audioFile.length() > 0L) { "Speech audio file is empty." }
        val base = serviceBaseUrl.trim().trimEnd('/')
        val endpoint = if (base.endsWith("/v1/lipsync")) base else "$base/v1/lipsync"
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("audio", audioFile.name, audioFile.asRequestBody("audio/wav".toMediaType()))
            .build()
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $token")
            .header("X-ASTRA-Speaker", speaker)
            .post(body)
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val detail = response.body?.string()?.take(1200).orEmpty()
                throw IllegalStateException("Lip-sync server returned HTTP ${response.code}: $detail")
            }
            val responseSpeaker = response.header("X-ASTRA-Speaker")?.uppercase()
            require(responseSpeaker == speaker) {
                "Lip-sync server returned the wrong character video."
            }
            val body = response.body ?: throw IllegalStateException("Empty lip-sync response.")
            val output = File(
                cacheDirectory,
                "astra_lipsync_${speaker.lowercase()}_${System.currentTimeMillis()}.mp4"
            )
            body.byteStream().use { input ->
                output.outputStream().use { target -> input.copyTo(target) }
            }
            val validMp4 = output.length() > 1024L && output.inputStream().use { stream ->
                val header = ByteArray(12)
                stream.read(header) == 12 &&
                    header.copyOfRange(4, 8).toString(Charsets.US_ASCII) == "ftyp"
            }
            if (!validMp4) {
                output.delete()
                throw IllegalStateException("Lip-sync response was not a valid MP4 video.")
            }
            return output
        }
    }
}

package com.astra.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * First offline MP4 renderer: turns the approved script into a clean 16:9
 * narrated title-card/slideshow video. It deliberately does not claim to
 * provide stock footage or generated cinematic clips.
 */
@OptIn(UnstableApi::class)
internal suspend fun renderAstraScriptVideo(
    context: Context,
    script: String,
    narrationFile: File,
    selectedPhotoUris: List<Uri> = emptyList(),
    vertical: Boolean = false
): File = suspendCancellableCoroutine { continuation ->
    val workDir = File(context.cacheDir, "astra-video-${UUID.randomUUID()}").apply { mkdirs() }
    val output = File(workDir, "ASTRA-YouTube-Video.mp4")
    var transformer: Transformer? = null
    var finished = false

    fun fail(error: Throwable) {
        if (!finished && continuation.isActive) {
            finished = true
            continuation.resumeWithException(error)
        }
    }

    try {
        val durationMs = MediaMetadataRetriever().run {
            try {
                setDataSource(narrationFile.absolutePath)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 60_000L
            } finally {
                release()
            }
        }.coerceAtLeast(15_000L)

        val narration = Regex("\\[NARRATION\\](.*?)\\[/NARRATION\\]", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(script).joinToString(" ") { it.groupValues[1].trim() }
            .ifBlank { script.replace(Regex("\\[/?NARRATION\\]", RegexOption.IGNORE_CASE), "") }
            .replace(Regex("\\s+"), " ").trim()

        val title = script.lineSequence().map { it.trim().removePrefix("#").trim() }
            .firstOrNull { it.isNotBlank() && !it.startsWith("[NARRATION]", true) }
            ?.take(100) ?: "Your story, created with ASTRA"

        val sentences = narration.split(Regex("(?<=[.!?。！？])\\s+"))
            .map { it.trim() }.filter { it.length > 12 }
        val chunks = if (sentences.isEmpty()) listOf(narration.take(500)) else
            sentences.chunked((sentences.size / 3).coerceAtLeast(1)).take(3).map { it.joinToString(" ") }
        val slideTitles = listOf("THE STORY", "KEY IDEAS", "THE BIG PICTURE")
        val cards = mutableListOf<Pair<String, String>>()
        cards += "ASTRA ORIGINAL" to title
        chunks.forEachIndexed { index, text ->
            cards += (slideTitles.getOrElse(index) { "MORE TO EXPLORE" }) to text.take(520)
        }
        cards += "THANK YOU FOR WATCHING" to "Subscribe for more.\nCreated with ASTRA."

        val visualUris = mutableListOf<Uri>()
        val titleImage = File(workDir, "title.png")
        titleImage.outputStream().use { stream -> drawCard(cards.first().first, cards.first().second, vertical).compress(Bitmap.CompressFormat.PNG, 100, stream) }
        visualUris += Uri.fromFile(titleImage)
        visualUris += selectedPhotoUris
        cards.drop(1).forEachIndexed { index, card ->
            val image = File(workDir, "slide-$index.png")
            image.outputStream().use { stream -> drawCard(card.first, card.second, vertical).compress(Bitmap.CompressFormat.PNG, 100, stream) }
            visualUris += Uri.fromFile(image)
        }
        val eachVisualDuration = (durationMs / visualUris.size).coerceAtLeast(500L)
        val imageItems = visualUris.mapIndexed { index, uri ->
            val item = MediaItem.Builder()
                .setUri(uri)
                .setImageDurationMs(if (index == visualUris.lastIndex) durationMs - eachVisualDuration * index else eachVisualDuration)
                .build()
            EditedMediaItem.Builder(item).setFrameRate(30).build()
        }

        val videoSequence = EditedMediaItemSequence.withAudioAndVideoFrom(imageItems)
        val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(narrationFile))).build()
        val audioSequence = EditedMediaItemSequence.withAudioFrom(listOf(audioItem))
        val composition = Composition.Builder(videoSequence, audioSequence).build()

        transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (!finished && continuation.isActive) {
                        finished = true
                        continuation.resume(output)
                    }
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    fail(IllegalStateException("MP4 export failed: ${exportException.message}", exportException))
                }
            })
            .build()
        transformer?.start(composition, output.absolutePath)
    } catch (e: Exception) {
        fail(e)
    }

    continuation.invokeOnCancellation { transformer?.cancel() }
}

private fun drawCard(heading: String, body: String, vertical: Boolean): Bitmap {
    val width = if (vertical) 720 else 1280
    val height = if (vertical) 1280 else 720
    val left = if (vertical) 64f else 130f
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), 0xFF071426.toInt(), 0xFF142D49.toInt(), Shader.TileMode.CLAMP)
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), background)
    val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF35C9FF.toInt() }
    canvas.drawRoundRect(left - 28f, 110f, left - 16f, height - 110f, 7f, 7f, accent)
    val brand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8EDFFF.toInt()
        textSize = if (vertical) 20f else 27f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    canvas.drawText("ASTRA  •  YOUTUBE CREATOR", left, 112f, brand)

    val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = if (vertical) 42f else 54f
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    var y = if (vertical) 300f else 220f
    y = drawWrapped(canvas, heading, left, y, width - left * 2f, headingPaint, if (vertical) 58f else 66f, if (vertical) 5 else 3)
    val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE0EAF5.toInt()
        textSize = if (vertical) 29f else 34f
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    drawWrapped(canvas, body, left, y + 35f, width - left * 2f, bodyPaint, if (vertical) 43f else 48f, if (vertical) 12 else 7)
    val footer = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8AA6C0.toInt(); textSize = if (vertical) 18f else 22f }
    canvas.drawText("A STORY BUILT WITH ASTRA", left, height - 55f, footer)
    return bitmap
}

private fun drawWrapped(
    canvas: Canvas,
    text: String,
    x: Float,
    startY: Float,
    maxWidth: Float,
    paint: Paint,
    lineHeight: Float,
    maxLines: Int = 3
): Float {
    var y = startY
    var lineCount = 0
    text.split("\n").forEach { paragraph ->
        var remaining = paragraph.trim()
        while (remaining.isNotEmpty() && lineCount < maxLines) {
            val count = paint.breakText(remaining, true, maxWidth, null)
            if (count <= 0) break
            var end = count
            if (count < remaining.length) {
                val space = remaining.lastIndexOf(' ', count - 1)
                if (space > 0) end = space
            }
            canvas.drawText(remaining.substring(0, end).trim(), x, y, paint)
            remaining = remaining.substring(end).trim()
            y += lineHeight
            lineCount++
        }
        if (lineCount >= maxLines) return y
    }
    return y
}


/** Creates a standalone cover image for the current video or Short. */
@OptIn(UnstableApi::class)
internal fun createAstraThumbnail(context: Context, script: String, vertical: Boolean = false): File {
    val title = script.lineSequence().map { it.trim().removePrefix("#").trim() }
        .firstOrNull { it.isNotBlank() && !it.startsWith("[NARRATION]", true) }
        ?.take(100) ?: "Your story, created with ASTRA"
    val output = File(context.cacheDir, "astra-thumbnail-${UUID.randomUUID()}.jpg")
    output.outputStream().use { stream ->
        drawCard("ASTRA VIDEO", title, vertical).compress(Bitmap.CompressFormat.JPEG, 94, stream)
    }
    return output
}

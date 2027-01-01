package com.astra.assistant

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/**
 * Continuously displays ASTRA's uploaded video. The clip is muted so Android
 * TTS remains the only voice. The original portrait is a playback fallback.
 */
@Composable
fun AstraPhotoAvatar(
    speaking: Boolean,
    mouthOpen: Float,
    mouthWidth: Float = 1f,
    refreshKey: Int,
    expression: AstraExpression = AstraExpression.IDLE,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val photoFile = remember { File(context.filesDir, "astra_avatar.png") }
    val bitmap = remember(refreshKey, photoFile.lastModified()) {
        val imported = if (photoFile.exists()) {
            runCatching { BitmapFactory.decodeFile(photoFile.absolutePath) }.getOrNull()
        } else null
        val original = runCatching {
            context.assets.open("file_00000000a34481f4a20ef9d94b73a098.png").use {
                BitmapFactory.decodeStream(it)
            }
        }.getOrNull()
        imported ?: original
            ?: BitmapFactory.decodeResource(context.resources, R.drawable.astra_avatar)
    }

    // This state is read by the media prepared callback, which may run after
    // Compose has already changed the speaking state.
    val shouldPlay = remember { mutableStateOf(speaking) }
    val videoFailed = remember { mutableStateOf(false) }
    val videoFile = remember(context) {
        File(context.cacheDir, "astra_talking.mp4").also { file ->
            if (!file.exists() || file.length() == 0L) {
                context.assets.open("astra_talking.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
            }
        }
    }
    val videoView = remember(context, videoFile) {
        VideoView(context).apply {
            setVideoPath(videoFile.absolutePath)
            setOnPreparedListener { player ->
                player.setVolume(0f, 0f)
                player.setVideoScalingMode(android.media.MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                player.isLooping = true
                if (shouldPlay.value) start() else {
                    pause()
                    seekTo(0)
                }
            }
            setOnErrorListener { _, _, _ ->
                videoFailed.value = true
                true
            }
        }
    }

    DisposableEffect(videoView) {
        onDispose {
            videoView.stopPlayback()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AgentStudioBackground(isAstra = true)
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "ASTRA original portrait",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )

        AndroidView(
            factory = { videoView },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = if (!videoFailed.value) 1f else 0f
                },
            update = { view ->
                shouldPlay.value = speaking
                if (!videoFailed.value) {
                    if (speaking) {
                        if (!view.isPlaying) view.start()
                    } else if (view.isPlaying) {
                        view.pause()
                        view.seekTo(0)
                    }
                }
            }
        )
    }
}

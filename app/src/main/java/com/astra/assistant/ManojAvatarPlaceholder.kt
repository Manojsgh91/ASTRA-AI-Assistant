package com.astra.assistant

import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/**
 * Continuously displays MANOJ's original uploaded video. It is muted;
 * Android TTS provides the voice.
 */
@Composable
fun ManojAvatarPlaceholder(
    speaking: Boolean,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shouldPlay = remember { mutableStateOf(speaking) }
    val videoFailed = remember { mutableStateOf(false) }
    val videoFile = remember(context) {
        File(context.cacheDir, "Manoj.mp4").also { file ->
            if (!file.exists() || file.length() == 0L) {
                context.assets.open("Manoj.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
            }
        }
    }
    val videoView = remember(context, videoFile) {
        VideoView(context).apply {
            setVideoPath(videoFile.absolutePath)
            setOnPreparedListener { player ->
                player.setVolume(0f, 0f)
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
        onDispose { videoView.stopPlayback() }
    }

    Box(
        modifier = modifier
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF10172B), Color(0xFF080E1A))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { videoView },
            modifier = Modifier.fillMaxSize().then(
                Modifier.graphicsLayer { alpha = if (videoFailed.value) 0f else 1f }
            ),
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

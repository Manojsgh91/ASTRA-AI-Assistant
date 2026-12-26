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
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Shows MANOJ's uploaded HeyGen clip while he is speaking.
 * The clip is muted; Android TTS provides the voice.
 */
@Composable
fun ManojAvatarPlaceholder(
    speaking: Boolean,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shouldPlay = remember { mutableStateOf(speaking) }
    val videoFailed = remember { mutableStateOf(false) }
    val videoView = remember(context) {
        VideoView(context).apply {
            setVideoURI(Uri.parse("file:///android_asset/Manoj.mp4"))
            setOnPreparedListener { player ->
                player.setVolume(0f, 0f)
                player.isLooping = true
                if (shouldPlay.value) start()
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
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                shouldPlay.value = speaking
                if (speaking && !videoFailed.value) {
                    view.start()
                } else {
                    view.pause()
                    view.seekTo(0)
                }
            }
        )
    }
}

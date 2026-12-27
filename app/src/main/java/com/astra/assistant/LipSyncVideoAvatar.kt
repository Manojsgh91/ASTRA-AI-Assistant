package com.astra.assistant

import android.widget.VideoView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/** Plays the generated MP4 once. Its embedded audio is the exact TTS audio used for animation. */
@Composable
fun LipSyncVideoAvatar(
    path: String,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val video = remember(path) { File(path) }
    val player = remember(context, path) {
        VideoView(context).apply {
            setVideoPath(video.absolutePath)
            setOnPreparedListener { media ->
                media.isLooping = false
                media.setVideoScalingMode(android.media.MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                media.setVolume(1f, 1f)
                start()
            }
            setOnCompletionListener { onComplete() }
            setOnErrorListener { _, _, _ ->
                onComplete()
                true
            }
        }
    }
    DisposableEffect(player) {
        onDispose { player.stopPlayback() }
    }
    Box(modifier = modifier.fillMaxSize()) {
        AgentStudioBackground(isAstra = path.contains("astra", ignoreCase = true))
        AndroidView(factory = { player }, modifier = Modifier.fillMaxSize())
    }
}

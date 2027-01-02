package com.astra.assistant

import android.graphics.BitmapFactory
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/**
 * Shows one ASTRA portrait at a time. The still image is used only if the
 * talking-video asset fails; it is never drawn underneath the video.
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

    val shouldPlay = remember { mutableStateOf(speaking) }
    val videoFailed = remember { mutableStateOf(false) }
    val videoFile = remember(context) {
        File(context.cacheDir, "astra_talking.mp4").also { file ->
            if (!file.exists() || file.length() == 0L) {
                runCatching {
                    context.assets.open("astra_talking.mp4").use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    }
                }.onFailure { videoFailed.value = true }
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
        onDispose { videoView.stopPlayback() }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AgentStudioBackground(isAstra = true)
        if (videoFailed.value) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "ASTRA portrait",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            AndroidView(
                factory = { videoView },
                modifier = Modifier.fillMaxSize(),
                update = { view ->
                    shouldPlay.value = speaking
                    if (speaking) {
                        if (!view.isPlaying) view.start()
                    } else if (view.isPlaying) {
                        view.pause()
                        view.seekTo(0)
                    }
                }
            )
        }
    }
}

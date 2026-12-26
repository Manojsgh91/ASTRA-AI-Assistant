package com.astra.assistant

import android.graphics.BitmapFactory
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.min

/**
 * Animates the exact portrait committed in app/src/main/assets.
 * Existing locally imported portraits and the drawable fallback remain supported.
 */
@Composable
fun AstraPhotoAvatar(
    speaking: Boolean,
    refreshKey: Int,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val photoFile = remember { File(context.filesDir, "astra_avatar.png") }

    val bitmap = remember(refreshKey, photoFile.lastModified()) {
        val local = if (photoFile.exists()) {
            runCatching { BitmapFactory.decodeFile(photoFile.absolutePath) }.getOrNull()
        } else null
        val repositoryOriginal = runCatching {
            context.assets.open("file_00000000a34481f4a20ef9d94b73a098.png").use {
                BitmapFactory.decodeStream(it)
            }
        }.getOrNull()
        local ?: repositoryOriginal
            ?: BitmapFactory.decodeResource(context.resources, R.drawable.astra_avatar)
    }

    var blink by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2600L)
            blink = true
            delay(105L)
            blink = false
            delay(180L)
        }
    }

    val motion = rememberInfiniteTransition(label = "astra-face-motion")
    val mouthPulse by motion.animateFloat(
        initialValue = 0.08f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(175),
            repeatMode = RepeatMode.Reverse
        ),
        label = "astra-lip-sync"
    )
    val gazeX by motion.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(3100),
            repeatMode = RepeatMode.Reverse
        ),
        label = "astra-eye-gaze-x"
    )
    val gazeY by motion.animateFloat(
        initialValue = 0.35f,
        targetValue = -0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(2300),
            repeatMode = RepeatMode.Reverse
        ),
        label = "astra-eye-gaze-y"
    )

    Box(modifier = modifier) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "ASTRA original portrait",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
            )
            Canvas(Modifier.fillMaxSize()) {
                val imageRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
                val imageWidth = min(size.width, size.height * imageRatio)
                val imageHeight = imageWidth / imageRatio
                val left = (size.width - imageWidth) / 2f
                val top = (size.height - imageHeight) / 2f

                val eyeY = top + imageHeight * 0.132f
                val eyeWidth = imageWidth * 0.043f
                val pupilWidth = imageWidth * 0.010f
                val pupilHeight = imageHeight * 0.006f
                listOf(0.399f, 0.505f).forEach { x ->
                    if (blink) {
                        drawLine(
                            color = Color(0xFF30252B),
                            start = Offset(left + imageWidth * x - eyeWidth / 2f, eyeY),
                            end = Offset(left + imageWidth * x + eyeWidth / 2f, eyeY),
                            strokeWidth = (imageWidth * 0.0025f).coerceAtLeast(1.5f)
                        )
                    } else {
                        drawOval(
                            color = Color(0xFF30252B),
                            topLeft = Offset(
                                left + imageWidth * x - pupilWidth / 2f +
                                    gazeX * imageWidth * 0.0022f,
                                eyeY - pupilHeight / 2f +
                                    gazeY * imageHeight * 0.0012f
                            ),
                            size = Size(pupilWidth, pupilHeight)
                        )
                    }
                }

                if (speaking) {
                    val mouthCenter = Offset(
                        left + imageWidth * 0.466f,
                        top + imageHeight * 0.187f
                    )
                    val mouthWidth = imageWidth * 0.034f
                    val mouthHeight = imageHeight * (0.0035f + 0.014f * mouthPulse)
                    drawOval(
                        color = Color(0xFF7D2945),
                        topLeft = Offset(
                            mouthCenter.x - mouthWidth / 2f,
                            mouthCenter.y - mouthHeight / 2f
                        ),
                        size = Size(mouthWidth, mouthHeight)
                    )
                    drawOval(
                        color = Color(0xFFE66C89),
                        topLeft = Offset(
                            mouthCenter.x - mouthWidth * 0.40f,
                            mouthCenter.y + mouthHeight * 0.10f
                        ),
                        size = Size(mouthWidth * 0.80f, mouthHeight * 0.30f)
                    )
                }
            }
        }
    }
}
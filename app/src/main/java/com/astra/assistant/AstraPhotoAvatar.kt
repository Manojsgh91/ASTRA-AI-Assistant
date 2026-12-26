package com.astra.assistant

import android.graphics.BitmapFactory
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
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
import kotlin.random.Random

/**
 * Animated rendering layer over ASTRA's original portrait.
 * No replacement artwork is generated: the repository PNG remains the base image.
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

    var blink by remember { mutableStateOf(false) }
    val blinkAmount by animateFloatAsState(
        targetValue = if (blink) 1f else 0f,
        animationSpec = tween(durationMillis = 85),
        label = "natural-blink"
    )
    // Some Android TTS engines do not emit onRangeStart callbacks.
    // In that case, keep the portrait visibly talking instead of freezing
    // at the initial mouth-open value supplied by MainActivity.
    val fallbackSpeechPulse by rememberInfiniteTransition(label = "speech-fallback")
        .animateFloat(
            initialValue = 0.16f,
            targetValue = 0.62f,
            animationSpec = infiniteRepeatable(
                animation = tween(210),
                repeatMode = RepeatMode.Reverse
            ),
            label = "speech-fallback-mouth"
        )
    val mouthTarget = when {
        !speaking -> 0f
        mouthOpen in 0.24f..0.26f -> fallbackSpeechPulse
        else -> mouthOpen.coerceIn(0f, 1f)
    }
    val animatedMouthOpen by animateFloatAsState(
        targetValue = mouthTarget,
        animationSpec = tween(durationMillis = 75),
        label = "speech-mouth-easing"
    )
    val animatedMouthWidth by animateFloatAsState(
        targetValue = if (speaking) mouthWidth.coerceIn(0.55f, 1.25f) else 1f,
        animationSpec = tween(durationMillis = 65),
        label = "speech-mouth-width"
    )
    LaunchedEffect(Unit) {
        while (true) {
            // Human-like variation avoids a mechanical, metronomic blink.
            delay(Random.nextLong(2200L, 4700L))
            blink = true
            delay(Random.nextLong(75L, 115L))
            blink = false
            // Occasionally add a short second blink.
            if (Random.nextFloat() < 0.16f) {
                delay(130L)
                blink = true
                delay(75L)
                blink = false
            }
        }
    }

    var gazeTarget by remember { mutableStateOf(0f) }
    val gaze by animateFloatAsState(
        targetValue = gazeTarget,
        animationSpec = tween(durationMillis = 240),
        label = "natural-eye-saccade"
    )
    LaunchedEffect(Unit) {
        while (true) {
            // Short, irregular eye movements with pauses feel less robotic
            // than continuously sweeping the pupils from side to side.
            delay(Random.nextLong(650L, 1650L))
            gazeTarget = Random.nextFloat() * 2f - 1f
            delay(Random.nextLong(180L, 420L))
            gazeTarget = Random.nextFloat() * 1.1f - 0.55f
        }
    }
    val transition = rememberInfiniteTransition(label = "astra-expression-motion")
    val browMotion by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eyebrow-expression"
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
                val ratio = bitmap.width.toFloat() / bitmap.height.toFloat()
                val imageWidth = min(size.width, size.height * ratio)
                val imageHeight = imageWidth / ratio
                val left = (size.width - imageWidth) / 2f
                val top = (size.height - imageHeight) / 2f

                // Face landmarks are relative to the supplied portrait, so resizing
                // the UI does not move the animation away from the face.
                val eyeY = top + imageHeight * 0.132f
                val eyeWidth = imageWidth * 0.043f
                val pupilWidth = imageWidth * 0.010f
                val pupilHeight = imageHeight * 0.006f
                val gazeScale = when (expression) {
                    AstraExpression.LISTENING -> 1.0f
                    AstraExpression.THINKING -> -0.65f
                    else -> 0.55f
                }

                listOf(0.399f, 0.505f).forEach { x ->
                    val pupilX = left + imageWidth * x +
                        gaze * imageWidth * 0.0020f * gazeScale
                    val visiblePupilHeight = pupilHeight * (1f - blinkAmount)
                    if (visiblePupilHeight > 0.25f) {
                        drawOval(
                            color = Color(0xFF30252B),
                            topLeft = Offset(
                                pupilX - pupilWidth / 2f,
                                eyeY - visiblePupilHeight / 2f
                            ),
                            size = Size(pupilWidth, visiblePupilHeight)
                        )
                    }
                    // Blend the eyelid over the pupil while closing/opening,
                    // avoiding a sudden switch between an open eye and a line.
                    if (blinkAmount > 0.02f) {
                        drawLine(
                            color = Color(0xFF30252B).copy(alpha = blinkAmount),
                            start = Offset(left + imageWidth * x - eyeWidth / 2f, eyeY),
                            end = Offset(left + imageWidth * x + eyeWidth / 2f, eyeY),
                            strokeWidth = (imageWidth * 0.0025f).coerceAtLeast(1.5f)
                        )
                    }
                }

                // Very restrained eyebrow movement gives expression cues while
                // leaving the original face, glasses and styling intact.
                val browBaseY = top + imageHeight * 0.119f
                val browShift = when (expression) {
                    AstraExpression.HAPPY -> -imageHeight * 0.0012f * browMotion
                    AstraExpression.SURPRISED -> -imageHeight * 0.0020f
                    AstraExpression.CONCERNED -> imageHeight * 0.0015f * browMotion
                    else -> 0f
                }
                listOf(0.399f, 0.505f).forEach { x ->
                    drawLine(
                        color = Color(0x6630252B),
                        start = Offset(left + imageWidth * x - eyeWidth * 0.42f, browBaseY + browShift),
                        end = Offset(left + imageWidth * x + eyeWidth * 0.42f, browBaseY + browShift),
                        strokeWidth = (imageWidth * 0.0014f).coerceAtLeast(1f)
                    )
                }

                if (speaking) {
                    val mouthCenter = Offset(
                        left + imageWidth * 0.466f,
                        top + imageHeight * 0.187f
                    )
                    val mouthShapeWidth = imageWidth * 0.034f * animatedMouthWidth
                    val expressionScale = if (expression == AstraExpression.HAPPY) 1.12f else 1f
                    val mouthHeight = imageHeight *
                        (0.0025f + 0.017f * animatedMouthOpen) * expressionScale
                    drawOval(
                        color = Color(0xFF7D2945),
                        topLeft = Offset(
                            mouthCenter.x - mouthShapeWidth / 2f,
                            mouthCenter.y - mouthHeight / 2f
                        ),
                        size = Size(mouthShapeWidth, mouthHeight)
                    )
                    drawOval(
                        color = Color(0xFFE66C89),
                        topLeft = Offset(
                            mouthCenter.x - mouthShapeWidth * 0.40f,
                            mouthCenter.y + mouthHeight * 0.10f
                        ),
                        size = Size(mouthShapeWidth * 0.80f, mouthHeight * 0.30f)
                    )
                }
            }
        }
    }
}
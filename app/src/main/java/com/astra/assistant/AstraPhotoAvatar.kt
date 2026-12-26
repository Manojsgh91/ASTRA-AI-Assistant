package com.astra.assistant

import android.graphics.BitmapFactory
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
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
 * Uses the exact portrait selected by the user and stored as filesDir/astra_avatar.png.
 * The portrait itself is never redrawn or replaced; only small animated overlays are drawn.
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
        if (photoFile.exists()) {
            runCatching { BitmapFactory.decodeFile(photoFile.absolutePath) }.getOrNull()
        } else null
    }

    var blink by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2800L)
            blink = true
            delay(115L)
            blink = false
        }
    }

    val mouthMotion by rememberInfiniteTransition(label = "astra-mouth").animateFloat(
        initialValue = 0.12f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(185),
            repeatMode = RepeatMode.Reverse
        ),
        label = "mouth-opening"
    )

    Box(modifier = modifier) {
        if (bitmap != null) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "ASTRA original avatar",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )

                Canvas(Modifier.fillMaxSize()) {
                    val imageRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
                    val imageWidth = min(size.width, size.height * imageRatio)
                    val imageHeight = imageWidth / imageRatio
                    val left = (size.width - imageWidth) / 2f
                    val top = (size.height - imageHeight) / 2f

                    // Subtle lip movement positioned over the mouth in the supplied portrait.
                    if (speaking) {
                        val mouthCenter = Offset(left + imageWidth * 0.466f, top + imageHeight * 0.187f)
                        val mouthWidth = imageWidth * 0.034f
                        val mouthHeight = imageHeight * (0.0045f + 0.012f * mouthMotion)
                        drawOval(
                            color = Color(0xFF7D2945),
                            topLeft = Offset(mouthCenter.x - mouthWidth / 2f, mouthCenter.y - mouthHeight / 2f),
                            size = Size(mouthWidth, mouthHeight)
                        )
                        drawOval(
                            color = Color(0xFFE66C89),
                            topLeft = Offset(mouthCenter.x - mouthWidth * 0.42f, mouthCenter.y + mouthHeight * 0.12f),
                            size = Size(mouthWidth * 0.84f, mouthHeight * 0.34f)
                        )
                    }

                    // Brief, soft eyelid strokes simulate a natural blink without changing the portrait.
                    if (blink) {
                        val eyeY = top + imageHeight * 0.132f
                        val eyeWidth = imageWidth * 0.043f
                        val eyeStroke = (imageWidth * 0.0025f).coerceAtLeast(1.5f)
                        listOf(0.399f, 0.505f).forEach { x ->
                            drawLine(
                                color = Color(0xFF30252B),
                                start = Offset(left + imageWidth * x - eyeWidth / 2f, eyeY),
                                end = Offset(left + imageWidth * x + eyeWidth / 2f, eyeY),
                                strokeWidth = eyeStroke
                            )
                        }
                    }
                }
            }
        } else {
            // No substitute character: the app waits for the user's original portrait to be selected.
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
            ) {
                androidx.compose.material3.Text(
                    "Add your original ASTRA portrait",
                    color = Color(0xFF35C9FF)
                )
                androidx.compose.material3.Text(
                    "Use SET PHOTO above to load the exact image",
                    color = Color.LightGray
                )
            }
        }
    }
}

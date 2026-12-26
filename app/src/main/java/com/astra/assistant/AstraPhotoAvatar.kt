package com.astra.assistant

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import java.io.File

/**
 * Displays the user's original ASTRA portrait without overlays or animation.
 * The source image is left untouched: no eye, mouth, gaze, or expression drawing.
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

    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = "ASTRA original portrait",
        modifier = modifier.fillMaxSize(),
        contentScale = ContentScale.Fit
    )
}

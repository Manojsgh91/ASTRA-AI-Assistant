package com.astra.assistant

import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext

/** Displays NOVA's supplied portrait as the full-screen second agent. */
@Composable
fun NovaPhotoAvatar(
    speaking: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bitmap = remember {
        runCatching {
            context.assets.open("nova_avatar.png").use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }
    val scale = animateFloatAsState(
        targetValue = if (speaking) 1.018f else 1f,
        label = "nova-speaking-presence"
    )

    Box(modifier = modifier.fillMaxSize()) {
        AgentStudioBackground(isAstra = false)
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "NOVA portrait",
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
                contentScale = ContentScale.Crop
            )
        }
    }
}

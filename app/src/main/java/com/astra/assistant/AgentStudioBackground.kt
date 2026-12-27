package com.astra.assistant

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Lightweight animated studio backdrop. It uses Compose drawing only:
 * no network images, paid assets, or extra runtime permissions.
 */
@Composable
fun AgentStudioBackground(
    isAstra: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "agent-studio")
    val pulse by transition.animateFloat(
        initialValue = 0.52f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(tween(4200), RepeatMode.Reverse),
        label = "studio-glow"
    )
    val drift by transition.animateFloat(
        initialValue = -22f,
        targetValue = 22f,
        animationSpec = infiniteRepeatable(tween(9000), RepeatMode.Reverse),
        label = "studio-drift"
    )

    val accent = if (isAstra) Color(0xFF28C8FF) else Color(0xFFB98CFF)
    val deep = if (isAstra) Color(0xFF071827) else Color(0xFF171126)
    val base = if (isAstra) Color(0xFF030912) else Color(0xFF0B0914)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(deep, base, Color(0xFF02040A))
                )
            )
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(x = drift.dp, y = (-48).dp)
                .size(330.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.24f * pulse),
                            accent.copy(alpha = 0.07f * pulse),
                            Color.Transparent
                        )
                    ),
                    CircleShape
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(x = (-drift).dp, y = 76.dp)
                .size(270.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.15f * pulse),
                            Color.Transparent
                        )
                    ),
                    CircleShape
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(235.dp)
                .border(1.dp, accent.copy(alpha = 0.10f), CircleShape)
        )
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(190.dp)
                .border(1.dp, accent.copy(alpha = 0.07f), CircleShape)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.68f to Color.Transparent,
                        1f to Color(0x66000000)
                    )
                )
        )
    }
}

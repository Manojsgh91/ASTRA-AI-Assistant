
package com.astra.assistant

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

enum class AstraExpression {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    HAPPY,
    CONCERNED,
    SURPRISED
}

@Composable
fun AstraAvatar(
    expression: AstraExpression,
    modifier: Modifier = Modifier
) {
    val animation = rememberInfiniteTransition(label = "astra_face")

    val blink = animation.animateFloat(
        initialValue = 1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 3600
                1f at 0
                1f at 3200
                0.08f at 3260
                1f at 3340
                1f at 3600
            },
            repeatMode = RepeatMode.Restart
        ),
        label = "blink"
    )

    val mouthMovement = animation.animateFloat(
        initialValue = 0.2f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(
                durationMillis = 260,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "mouth"
    )

    val eyeHeight = when (expression) {
        AstraExpression.SURPRISED -> 1.35f
        AstraExpression.THINKING -> 0.85f
        else -> 1f
    }

    val eyeOpen = if (expression == AstraExpression.LISTENING) {
        1f
    } else {
        blink.value
    }

    val mouthOpen = if (expression == AstraExpression.SPEAKING) {
        mouthMovement.value
    } else {
        0f
    }

    val faceColor = Color(0xFFFFD9C5)
    val eyeColor = Color(0xFF30232A)
    val glowColor = Color(0xFF35C9FF)

    Canvas(
        modifier = modifier.size(190.dp)
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val faceRadius = size.minDimension * 0.36f

        drawCircle(
            color = glowColor.copy(alpha = 0.10f),
            radius = faceRadius * 1.42f,
            center = Offset(cx, cy)
        )

        drawCircle(
            color = glowColor.copy(alpha = 0.28f),
            radius = faceRadius * 1.18f,
            center = Offset(cx, cy)
        )

        drawCircle(
            color = faceColor,
            radius = faceRadius,
            center = Offset(cx, cy)
        )

        // Hair silhouette
        drawCircle(
            color = Color(0xFF241A25),
            radius = faceRadius * 1.02f,
            center = Offset(cx, cy - faceRadius * 0.12f)
        )

        drawCircle(
            color = faceColor,
            radius = faceRadius * 0.91f,
            center = Offset(cx, cy + faceRadius * 0.09f)
        )

        // Hairline
        drawArc(
            color = Color(0xFF241A25),
            startAngle = 185f,
            sweepAngle = 170f,
            useCenter = false,
            topLeft = Offset(
                cx - faceRadius * 0.94f,
                cy - faceRadius * 0.91f
            ),
            size = androidx.compose.ui.geometry.Size(
                faceRadius * 1.88f,
                faceRadius * 1.42f
            ),
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = faceRadius * 0.22f,
                cap = StrokeCap.Round
            )
        )

        // Eyes
        val eyeY = cy - faceRadius * 0.04f
        val eyeSpacing = faceRadius * 0.38f
        val eyeRadius = faceRadius * 0.075f

        for (side in listOf(-1f, 1f)) {
            val eyeX = cx + eyeSpacing * side

            drawLine(
                color = eyeColor,
                start = Offset(
                    eyeX - eyeRadius * 1.5f,
                    eyeY - eyeRadius * eyeHeight
                ),
                end = Offset(
                    eyeX + eyeRadius * 1.5f,
                    eyeY - eyeRadius * eyeHeight
                ),
                strokeWidth = eyeRadius * 0.55f,
                cap = StrokeCap.Round
            )

            drawOval(
                color = eyeColor,
                topLeft = Offset(
                    eyeX - eyeRadius,
                    eyeY - eyeRadius * eyeOpen * eyeHeight
                ),
                size = androidx.compose.ui.geometry.Size(
                    eyeRadius * 2f,
                    eyeRadius * 2f * eyeOpen * eyeHeight
                )
            )
        }

        // Eyebrows
        val browLift = if (
            expression == AstraExpression.SURPRISED
        ) faceRadius * 0.13f else 0f

        for (side in listOf(-1f, 1f)) {
            val browX = cx + eyeSpacing * side

            drawLine(
                color = Color(0xFF49313A),
                start = Offset(
                    browX - eyeRadius * 1.7f,
                    eyeY - faceRadius * 0.18f - browLift
                ),
                end = Offset(
                    browX + eyeRadius * 1.7f,
                    eyeY - faceRadius * 0.21f - browLift
                ),
                strokeWidth = eyeRadius * 0.45f,
                cap = StrokeCap.Round
            )
        }

        // Mouth
        val mouthY = cy + faceRadius * 0.43f
        val mouthWidth = faceRadius * 0.34f

        when (expression) {
            AstraExpression.HAPPY -> {
                drawArc(
                    color = Color(0xFF9C4053),
                    startAngle = 15f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(
                        cx - mouthWidth,
                        mouthY - faceRadius * 0.17f
                    ),
                    size = androidx.compose.ui.geometry.Size(
                        mouthWidth * 2f,
                        faceRadius * 0.34f
                    ),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = faceRadius * 0.045f,
                        cap = StrokeCap.Round
                    )
                )
            }

            AstraExpression.CONCERNED -> {
                drawArc(
                    color = Color(0xFF9C4053),
                    startAngle = 195f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(
                        cx - mouthWidth,
                        mouthY - faceRadius * 0.02f
                    ),
                    size = androidx.compose.ui.geometry.Size(
                        mouthWidth * 2f,
                        faceRadius * 0.25f
                    ),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = faceRadius * 0.045f,
                        cap = StrokeCap.Round
                    )
                )
            }

            AstraExpression.SPEAKING -> {
                drawOval(
                    color = Color(0xFF873B50),
                    topLeft = Offset(
                        cx - mouthWidth * 0.55f,
                        mouthY - faceRadius * 0.12f
                    ),
                    size = androidx.compose.ui.geometry.Size(
                        mouthWidth * 1.1f,
                        faceRadius * (0.12f + mouthOpen * 0.27f)
                    )
                )
            }

            AstraExpression.SURPRISED -> {
                drawCircle(
                    color = Color(0xFF873B50),
                    radius = faceRadius * 0.09f,
                    center = Offset(cx, mouthY)
                )
            }

            else -> {
                drawLine(
                    color = Color(0xFF9C4053),
                    start = Offset(cx - mouthWidth * 0.55f, mouthY),
                    end = Offset(cx + mouthWidth * 0.55f, mouthY),
                    strokeWidth = faceRadius * 0.045f,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

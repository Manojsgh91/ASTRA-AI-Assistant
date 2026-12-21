
package com.astra.assistant

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.sceneview.SceneView
import io.github.sceneview.rememberModelInstance

@Composable
fun Astra3DAvatar(
    modifier: Modifier = Modifier
) {
    SceneView(
        modifier = modifier.fillMaxSize()
    ) {
        rememberModelInstance(
            modelLoader,
            "astra_avatar.glb"
        )?.let { instance ->
            ModelNode(
                modelInstance = instance,
                scaleToUnits = 1.65f,
                autoAnimate = true
            )
        }
    }
}

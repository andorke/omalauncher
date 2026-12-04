package dev.omalauncher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.launch

object MotionSpecs {
    val DeckSheetSpring: SpringSpec<Float> = spring(dampingRatio = 0.90f, stiffness = 460f)
    val TabPillSpring: SpringSpec<Float> = spring(dampingRatio = 0.72f, stiffness = 520f)
    val FolderMorphSpring: SpringSpec<Float> = spring(dampingRatio = 0.72f, stiffness = 400f)
    val FolderCloseSpring: SpringSpec<Float> = spring(dampingRatio = 0.90f, stiffness = 480f)
    val FolderCloseSpec: FiniteAnimationSpec<Float> = tween(210, easing = CubicBezierEasing(0.30f, 0f, 0.18f, 1f))
    val FolderSwitchOutSpec: FiniteAnimationSpec<Float> = tween(155, easing = CubicBezierEasing(0.40f, 0f, 1f, 1f))
    val PressReboundSpring: SpringSpec<Float> = spring(dampingRatio = 0.56f, stiffness = 580f)
    val CascadeSpring: SpringSpec<Float> = spring(dampingRatio = 0.74f, stiffness = 540f)
    val MessagePopSpring: SpringSpec<Float> = spring(dampingRatio = 0.76f, stiffness = 480f)
}

@Composable
fun Modifier.tactilePress(
    onTap: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    hapticOnTap: Boolean = false,
): Modifier {
    val scale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val tapNow by rememberUpdatedState(onTap)
    val longNow by rememberUpdatedState(onLongPress)
    val hapticNow by rememberUpdatedState(hapticOnTap)
    return this
        .graphicsLayer {
            val s = scale.value
            scaleX = s
            scaleY = s
        }
        .pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    scope.launch { scale.animateTo(0.92f, tween(75, easing = FastOutSlowInEasing)) }
                    tryAwaitRelease()
                    scope.launch { scale.animateTo(1f, MotionSpecs.PressReboundSpring) }
                },
                onTap = {
                    if (hapticNow) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    tapNow()
                },
                onLongPress = {
                    val lp = longNow ?: return@detectTapGestures
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    lp()
                },
            )
        }
}

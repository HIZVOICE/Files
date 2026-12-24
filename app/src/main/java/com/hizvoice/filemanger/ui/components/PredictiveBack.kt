package com.hizvoice.filemanger.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

/**
 * V1.5.35 predictive back everywhere (Hizvoice).
 *
 * Every BackHandler in the app is this handler (imported as
 * BackHandler): folders, viewers, player, Settings, sheets'
 * parent screens, tabs — one mechanism, no surface left on the
 * old instant back. The system edge gesture (manifest
 * enableOnBackInvokedCallback, Android 13+) streams progress
 * here; MainActivity's root follows the finger (scale +
 * slide toward the swipe edge, rounded corners) and the
 * action fires only when the gesture commits. Cancelling the
 * swipe throws CancellationException from the flow: nothing
 * fires, progress resets, the screen settles back.
 *
 * Player gestures are untouched: brightness/volume/list are
 * vertical drags inside the screen, double-tap seek and
 * horizontal track swipe start away from the system edge;
 * only the system back edge gesture drives this.
 */
object PredictiveBackState {
    var progress: Float by mutableFloatStateOf(0f)
    var swipeEdge: Int by mutableIntStateOf(BackEventCompat.EDGE_LEFT)

    fun reset() {
        progress = 0f
    }
}

@Composable
fun FilesBackHandler(
    enabled: Boolean = true,
    onBack: () -> Unit
) {
    PredictiveBackHandler(enabled = enabled) { progressFlow ->
        try {
            progressFlow.collect { event ->
                PredictiveBackState.progress =
                    event.progress.coerceIn(0f, 1f)
                PredictiveBackState.swipeEdge = event.swipeEdge
            }
            // Flow completed = gesture committed.
            PredictiveBackState.reset()
            onBack()
        } catch (e: CancellationException) {
            // Swipe cancelled: stay, settle back.
            PredictiveBackState.reset()
            throw e
        }
    }
}

package com.hizvoice.filemanger.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import com.hizvoice.filemanger.ui.theme.LocalGlassStyle
import com.hizvoice.filemanger.ui.theme.glassEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * THE pill (Hizvoice design rule, V1.1.0): one size everywhere,
 * modelled on the Trash Restore/Delete pills. Every action bar —
 * Trash, image viewer, ⋮ pill menu, selection bar, paste pill,
 * chip sheets, filter rows — uses these dimensions. Do not invent
 * local pill sizes.
 */
val PillHeight = 40.dp
val PillShape = RoundedCornerShape(50)
val PillContentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)

/** Standalone pill button (Trash, viewer bars, chip sheets). */
@Composable
fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true
) {
    val glass = LocalGlassStyle.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed && glass.glass && !glass.reduceEffects) 0.94f else 1f,
        label = "pillMorph"
    )
    val mod = modifier.height(PillHeight)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .glassEdge(PillShape)
    when {
        destructive && filled -> Button(
            onClick = onClick,
            enabled = enabled,
            shape = PillShape,
            contentPadding = PillContentPadding,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            ),
            interactionSource = interaction,
            modifier = mod
        ) { Text(label, maxLines = 1, softWrap = false) }
        filled -> Button(
            onClick = onClick,
            enabled = enabled,
            shape = PillShape,
            contentPadding = PillContentPadding,
            interactionSource = interaction,
            modifier = mod
        ) { Text(label, maxLines = 1, softWrap = false) }
        else -> OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = PillShape,
            contentPadding = PillContentPadding,
            colors = if (destructive) {
                ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            } else {
                ButtonDefaults.outlinedButtonColors()
            },
            interactionSource = interaction,
            modifier = mod
        ) { Text(label, maxLines = 1, softWrap = false) }
    }
}

/**
 * Word item inside a floating pill bar (⋮ menu, selection bar,
 * paste pill). Same 40dp height as [PillButton] so bars match.
 */
@Composable
fun PillItem(
    label: String,
    destructive: Boolean = false,
    // V1.5.4: dense action bars (selection bar, pill menu) pass
    // a smaller padding so more actions fit before the row has
    // to scroll; the default keeps every other bar unchanged.
    horizontalPadding: Dp = 14.dp,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(PillHeight)
            .clip(PillShape)
            .clickable { onClick() }
            .padding(horizontal = horizontalPadding)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (destructive) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            // Never wrap/clip a label mid-word ("More" -> "M"):
            // the bar scrolls or pins instead (V1.5.4).
            softWrap = false
        )
    }
}

/** Trailing-lambda form: PillButton("Label") { ... } */
@Composable
fun PillButton(
    label: String,
    filled: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    // modifier = Modifier disambiguates: without it this call
    // matches BOTH overloads and Kotlin resolved it to THIS
    // trailing-lambda overload -> infinite recursion ->
    // StackOverflowError on any screen using subcategory pills
    // (Audio/Videos/Images categories, logcat 2026-12-12).
    // Only the primary overload has a modifier parameter.
    PillButton(
        label = label, onClick = onClick, modifier = Modifier,
        filled = filled, destructive = destructive, enabled = enabled
    )
}

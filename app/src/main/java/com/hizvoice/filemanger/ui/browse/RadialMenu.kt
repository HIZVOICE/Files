package com.hizvoice.filemanger.ui.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.RadialAction
import com.hizvoice.filemanger.data.radialActions
import com.hizvoice.filemanger.ui.components.FileLeadingVisual
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * V1.5.17 radial option menu (Settings -> Menu style -> Radial).
 * Files' own take on Hizvoice's reference: the file thumbnail
 * sits in the center, actions ring around it with icon + word
 * (never icon-only), and Delete stays separate in red at the
 * bottom, away from the thumb path. More opens the same full
 * chip sheet as the pill menu; every action calls the exact
 * existing RowActions handler. Tap center or outside closes.
 * The ring radius clamps to the screen so items never clip at
 * the edges, in portrait or landscape.
 */
@Composable
internal fun RadialMenuOverlay(
    pillEntry: FileEntry?,
    actionsFor: (FileEntry) -> RowActions,
    onMore: (FileEntry) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var lastEntry by remember { mutableStateOf<FileEntry?>(null) }
    if (pillEntry != null) lastEntry = pillEntry
    val entry = pillEntry ?: lastEntry
    if (entry == null) return
    val actions = actionsFor(entry)
    val haptic = LocalHapticFeedback.current

    // Ring expansion: items fly out from the center on open.
    val progress = remember { Animatable(0f) }
    LaunchedEffect(pillEntry) {
        if (pillEntry != null) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 220))
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (pillEntry != null) {
            // Scrim + outside-tap dismiss, below the ring.
            Surface(
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f),
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) { onDismiss() }
            ) {}
        }
        AnimatedVisibility(
            visible = pillEntry != null,
            enter = fadeIn(tween(160)) + scaleIn(
                initialScale = 0.85f, animationSpec = tween(220)
            ),
            exit = fadeOut(tween(140)) + scaleOut(
                targetScale = 0.9f, animationSpec = tween(160)
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val ring = radialActions(entry.isDirectory)
                // Edge clamp: ring + item radius must fit the
                // narrower screen dimension, with margin.
                val maxRadius = minOf(maxWidth, maxHeight) / 2 - 44.dp
                val radius = 122.dp.coerceAtMost(maxRadius)
                    .coerceAtLeast(72.dp)

                val density = androidx.compose.ui.platform
                    .LocalDensity.current
                val radiusPx = with(density) { radius.toPx() }
                ring.forEachIndexed { index, action ->
                    // Start at the top, go clockwise.
                    val angle = -Math.PI / 2 +
                        index * 2 * Math.PI / ring.size
                    val dx = (radiusPx * cos(angle) *
                        progress.value).roundToInt()
                    val dy = (radiusPx * sin(angle) *
                        progress.value).roundToInt()
                    RadialItem(
                        action = action,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset { IntOffset(dx, dy) }
                            .graphicsLayer {
                                alpha = progress.value
                                scaleX = 0.6f + 0.4f * progress.value
                                scaleY = 0.6f + 0.4f * progress.value
                            }
                    ) {
                        when (action) {
                            RadialAction.SELECT -> {
                                onDismiss(); actions.onSelect()
                            }
                            RadialAction.COPY -> {
                                onDismiss(); actions.onCopy()
                            }
                            RadialAction.MOVE -> {
                                onDismiss(); actions.onMove()
                            }
                            RadialAction.SHARE -> {
                                onDismiss(); actions.onShare()
                            }
                            RadialAction.RENAME -> {
                                onDismiss(); actions.onRename()
                            }
                            RadialAction.MORE -> onMore(entry)
                        }
                    }
                }

                // Center: thumbnail + name; tap closes.
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme
                        .surfaceContainerHigh,
                    tonalElevation = 3.dp,
                    shadowElevation = 12.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(112.dp)
                        .semantics {
                            contentDescription =
                                "Close menu for ${entry.name}"
                        }
                        .clickable { onDismiss() }
                ) {
                    Column(
                        horizontalAlignment =
                            Alignment.CenterHorizontally,
                        modifier = Modifier.padding(
                            horizontal = 10.dp, vertical = 14.dp
                        )
                    ) {
                        FileLeadingVisual(entry = entry, size = 40.dp)
                        Text(
                            entry.name,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                // Delete: separate, red, bottom center — never
                // on the ring where a thumb lands by accident.
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor =
                        MaterialTheme.colorScheme.onErrorContainer,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 28.dp)
                        .semantics {
                            contentDescription =
                                "Delete ${entry.name}"
                        }
                        .clickable {
                            onDismiss(); actions.onDelete()
                        }
                ) {
                    Column(
                        horizontalAlignment =
                            Alignment.CenterHorizontally,
                        modifier = Modifier.padding(
                            horizontal = 28.dp, vertical = 8.dp
                        )
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                        Text("Delete", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RadialItem(
    action: RadialAction,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val (icon: ImageVector, label: String) = when (action) {
        RadialAction.SELECT -> Icons.Filled.CheckCircle to "Select"
        RadialAction.COPY -> Icons.Filled.ContentCopy to "Copy"
        RadialAction.MOVE -> Icons.Filled.DriveFileMove to "Move"
        RadialAction.SHARE -> Icons.Filled.Share to "Share"
        RadialAction.RENAME ->
            Icons.Filled.DriveFileRenameOutline to "Rename"
        RadialAction.MORE -> Icons.Filled.MoreHoriz to "More"
    }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        shadowElevation = 10.dp,
        modifier = modifier
            .size(68.dp)
            .semantics { contentDescription = label }
            .clickable { onClick() }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 10.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
            )
            Text(label, fontSize = 11.sp, maxLines = 1)
        }
    }
}

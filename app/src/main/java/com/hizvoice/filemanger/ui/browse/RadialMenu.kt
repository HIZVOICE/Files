package com.hizvoice.filemanger.ui.browse

import com.hizvoice.filemanger.ui.theme.glassEdge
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
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.MenuStyle
import com.hizvoice.filemanger.data.RadialAction
import com.hizvoice.filemanger.data.RadialSizes
import com.hizvoice.filemanger.data.SelectionRadialAction
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.selectionRadialActions
import com.hizvoice.filemanger.data.radialActions
import com.hizvoice.filemanger.ui.components.FileLeadingVisual
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * V1.5.17 radial option menu, shrunk ~30% in V1.5.18 (Settings -> Menu style -> Radial).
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
                val maxRadius = minOf(maxWidth, maxHeight) / 2 - 32.dp
                val radius = RadialSizes.RADIUS_DP.dp.coerceAtMost(maxRadius)
                    .coerceAtLeast(64.dp)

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
                        .size(RadialSizes.CENTER_DP.dp)
                        .glassEdge(CircleShape)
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
                            horizontal = 8.dp, vertical = 9.dp
                        )
                    ) {
                        FileLeadingVisual(entry = entry, size = RadialSizes.CENTER_THUMB_DP.dp)
                        Text(
                            entry.name,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 2.dp)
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
                        .padding(bottom = 20.dp)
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
                            horizontal = 20.dp, vertical = 6.dp
                        )
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("Delete", fontSize = 10.sp)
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
    RadialCircle(icon, label, modifier, onClick)
}

/**
 * One ring circle: icon + word (never icon-only), sized from
 * RadialSizes so the whole ring shrank ~30% in V1.5.18.
 */
@Composable
private fun RadialCircle(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
        modifier = modifier
            .size(RadialSizes.ITEM_DP.dp)
            .glassEdge(CircleShape)
            .semantics { contentDescription = label }
            .clickable { onClick() }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 6.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(19.dp)
            )
            Text(label, fontSize = 10.sp, maxLines = 1)
        }
    }
}

/**
 * V1.5.18 selection actions, Menu style aware. Pill keeps the
 * exact old FloatingSelectionBar. Radial: selection is a
 * persistent state, so instead of a modal bar a compact count
 * trigger sits bottom-right while selecting — files stay
 * tappable and the list scrolls. Tapping the trigger expands
 * the ring (Select all / Copy / Cut / Vault / Share /
 * Bookmark / Dev / Close around the selected count, Delete
 * separate red at the bottom). Tap center or outside closes
 * the ring only; selection survives. Close exits selection.
 * Select all and Bookmark keep the ring open (count updates);
 * every other action closes the ring and runs the exact
 * existing handler.
 */
@Composable
internal fun SelectionBarOrRadial(
    count: Int,
    onSelectAll: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    onTools: () -> Unit = {},
    onBookmark: () -> Unit = {},
    onMoveToVault: () -> Unit = {},
    showCountBadge: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    if (Settings.menuStyle(context) != MenuStyle.RADIAL) {
        FloatingSelectionBar(
            count = count,
            onSelectAll = onSelectAll,
            onCopy = onCopy,
            onMove = onMove,
            onShare = onShare,
            onDelete = onDelete,
            onClear = onClear,
            onTools = onTools,
            onBookmark = onBookmark,
            onMoveToVault = onMoveToVault,
            showCountBadge = showCountBadge,
            modifier = modifier
        )
        return
    }
    if (count <= 0) return
    var expanded by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(expanded) {
        if (expanded) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 220))
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        if (expanded) {
            Surface(
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f),
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) { expanded = false }
            ) {}
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val ring = selectionRadialActions()
                val maxRadius = minOf(maxWidth, maxHeight) / 2 - 32.dp
                val radius = RadialSizes.RADIUS_DP.dp
                    .coerceAtMost(maxRadius).coerceAtLeast(64.dp)
                val density = androidx.compose.ui.platform
                    .LocalDensity.current
                val radiusPx = with(density) { radius.toPx() }
                ring.forEachIndexed { index, action ->
                    val angle = -Math.PI / 2 +
                        index * 2 * Math.PI / ring.size
                    val dx = (radiusPx * cos(angle) *
                        progress.value).roundToInt()
                    val dy = (radiusPx * sin(angle) *
                        progress.value).roundToInt()
                    val (icon: ImageVector, label: String) =
                        when (action) {
                            SelectionRadialAction.SELECT_ALL ->
                                Icons.Filled.SelectAll to "Select all"
                            SelectionRadialAction.COPY ->
                                Icons.Filled.ContentCopy to "Copy"
                            SelectionRadialAction.CUT ->
                                Icons.Filled.ContentCut to "Cut"
                            SelectionRadialAction.VAULT ->
                                Icons.Filled.Lock to "Vault"
                            SelectionRadialAction.SHARE ->
                                Icons.Filled.Share to "Share"
                            SelectionRadialAction.BOOKMARK ->
                                Icons.Filled.Bookmark to "Bookmark"
                            SelectionRadialAction.DEV ->
                                Icons.Filled.Terminal to "Dev"
                            SelectionRadialAction.CLOSE ->
                                Icons.Filled.Close to "Close"
                        }
                    RadialCircle(
                        icon, label,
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
                            // Keep ring open: count updates live.
                            SelectionRadialAction.SELECT_ALL ->
                                onSelectAll()
                            SelectionRadialAction.BOOKMARK ->
                                onBookmark()
                            SelectionRadialAction.COPY -> {
                                expanded = false; onCopy()
                            }
                            SelectionRadialAction.CUT -> {
                                expanded = false; onMove()
                            }
                            SelectionRadialAction.VAULT -> {
                                expanded = false; onMoveToVault()
                            }
                            SelectionRadialAction.SHARE -> {
                                expanded = false; onShare()
                            }
                            SelectionRadialAction.DEV -> {
                                expanded = false; onTools()
                            }
                            SelectionRadialAction.CLOSE -> {
                                expanded = false; onClear()
                            }
                        }
                    }
                }
                // Center: selected count; tap closes ring only.
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme
                        .surfaceContainerHigh,
                    tonalElevation = 3.dp,
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(RadialSizes.CENTER_DP.dp)
                        .glassEdge(CircleShape)
                        .semantics {
                            contentDescription =
                                "$count selected, close menu"
                        }
                        .clickable { expanded = false }
                ) {
                    Column(
                        horizontalAlignment =
                            Alignment.CenterHorizontally,
                        modifier = Modifier.padding(vertical = 16.dp)
                    ) {
                        Text(
                            "$count",
                            style = MaterialTheme.typography
                                .headlineSmall,
                            maxLines = 1
                        )
                        Text(
                            "selected",
                            style = MaterialTheme.typography
                                .labelSmall,
                            maxLines = 1
                        )
                    }
                }
                // Delete: separate, red, bottom center.
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor =
                        MaterialTheme.colorScheme.onErrorContainer,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 20.dp)
                        .semantics {
                            contentDescription =
                                "Delete $count selected"
                        }
                        .clickable {
                            expanded = false; onDelete()
                        }
                ) {
                    Column(
                        horizontalAlignment =
                            Alignment.CenterHorizontally,
                        modifier = Modifier.padding(
                            horizontal = 20.dp, vertical = 6.dp
                        )
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("Delete", fontSize = 10.sp)
                    }
                }
            }
        } else {
            // Compact trigger: count button, bottom-right.
            // List stays scrollable and files tappable.
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor =
                    MaterialTheme.colorScheme.onPrimaryContainer,
                tonalElevation = 3.dp,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 12.dp)
                    .size(RadialSizes.TRIGGER_DP.dp)
                    .semantics {
                        contentDescription =
                            "$count selected, open actions"
                    }
                    .clickable { expanded = true }
            ) {
                Column(
                    horizontalAlignment =
                        Alignment.CenterHorizontally,
                    modifier = Modifier.padding(vertical = 7.dp)
                ) {
                    Text(
                        "$count",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1
                    )
                    Text(
                        "selected",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

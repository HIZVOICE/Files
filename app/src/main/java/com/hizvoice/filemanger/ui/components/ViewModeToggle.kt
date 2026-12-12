package com.hizvoice.filemanger.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.ViewMode

/**
 * V1.4.2 (Hizvoice): List/Grid toggle lives in the top bar on
 * every screen, next to ⋮ — one tap, no menu digging. The icon
 * shows the CURRENT mode; tapping switches it.
 *
 * V1.4.3: the toggle persists only its own [contextKey]
 * (a [com.hizvoice.filemanger.data.ViewContexts] key) — unless
 * "Apply view to all" is ticked in the Browse ⋮ menu, in which
 * case Settings writes the mode to every context. Callers load
 * their starting mode with Settings.viewMode(context, key,
 * default) using the same key.
 */
@Composable
fun ViewModeToggle(
    viewMode: ViewMode,
    contextKey: String,
    onChange: (ViewMode) -> Unit
) {
    val context = LocalContext.current
    IconButton(onClick = {
        val next = if (viewMode == ViewMode.GRID) ViewMode.LIST else ViewMode.GRID
        Settings.setViewMode(context, contextKey, next)
        onChange(next)
    }) {
        Icon(
            if (viewMode == ViewMode.GRID) Icons.Filled.GridView
            else Icons.Filled.ViewList,
            contentDescription = if (viewMode == ViewMode.GRID) {
                "Grid view — tap for list"
            } else {
                "List view — tap for grid"
            }
        )
    }
}

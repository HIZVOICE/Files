package com.hizvoice.filemanger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.data.ThemeMode
import com.hizvoice.filemanger.ui.browse.BrowseScreen
import com.hizvoice.filemanger.ui.onboarding.PermissionOnboardingScreen
import com.hizvoice.filemanger.ui.clean.CleanScreen
import com.hizvoice.filemanger.ui.ftp.FtpScreen
import com.hizvoice.filemanger.ui.reader.TextReaderScreen
import com.hizvoice.filemanger.ui.settings.SettingsScreen
import java.io.File

private enum class Tab(val label: String) { BROWSE("Browse"), CLEAN("Clean") }

/**
 * Root Compose UI: Browse / Clean bottom tabs.
 * V0.1.3: bar uses default NavigationBar height + system insets (the
 * forced 56dp clipped icons), hides on scroll down / returns on scroll
 * up, and back on Clean returns to Browse instead of exiting.
 * V0.1.4: Settings (theme) and FTP screens open as overlays from Browse;
 * back returns to Browse. Theme state is owned by MainActivity.
 */
@Composable
fun FilesApp(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onDynamicColorChange: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    var showOnboarding by remember {
        mutableStateOf(
            !Permissions.isOnboardingSeen(context) || !Permissions.hasAllFilesAccess()
        )
    }
    if (showOnboarding) {
        PermissionOnboardingScreen(onDone = {
            Permissions.setOnboardingSeen(context)
            showOnboarding = false
        })
        return
    }

    var tab by remember { mutableStateOf(Tab.BROWSE) }
    var openTextFile by remember { mutableStateOf<File?>(null) }
    var barVisible by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }
    var showFtp by remember { mutableStateOf(false) }

    val textFile = openTextFile
    if (textFile != null) {
        BackHandler { openTextFile = null }
        TextReaderScreen(file = textFile, onBack = { openTextFile = null })
        return
    }

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(
            themeMode = themeMode,
            dynamicColor = dynamicColor,
            onThemeModeChange = onThemeModeChange,
            onDynamicColorChange = onDynamicColorChange,
            onBack = { showSettings = false }
        )
        return
    }

    if (showFtp) {
        BackHandler { showFtp = false }
        FtpScreen(onBack = { showFtp = false })
        return
    }

    BackHandler(enabled = tab == Tab.CLEAN) {
        tab = Tab.BROWSE
        barVisible = true
    }

    Scaffold(
        bottomBar = {
            AnimatedVisibility(
                visible = barVisible,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it })
            ) {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == Tab.BROWSE,
                        onClick = { tab = Tab.BROWSE },
                        icon = {
                            Icon(
                                Icons.Filled.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        label = { Text("Browse", style = MaterialTheme.typography.labelSmall) }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.CLEAN,
                        onClick = { tab = Tab.CLEAN },
                        icon = {
                            Icon(
                                Icons.Filled.CleaningServices,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        label = { Text("Clean", style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (tab) {
                Tab.BROWSE -> BrowseScreen(
                    onOpenTextFile = { openTextFile = it },
                    onBarVisibilityChange = { barVisible = it },
                    onOpenSettings = { showSettings = true },
                    onOpenFtp = { showFtp = true }
                )
                Tab.CLEAN -> CleanScreen(
                    onBarVisibilityChange = { barVisible = it }
                )
            }
        }
    }
}

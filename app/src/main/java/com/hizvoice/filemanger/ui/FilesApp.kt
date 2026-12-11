package com.hizvoice.filemanger.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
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
import com.hizvoice.filemanger.ui.browse.BrowseScreen
import com.hizvoice.filemanger.ui.onboarding.PermissionOnboardingScreen
import com.hizvoice.filemanger.ui.clean.CleanScreen
import com.hizvoice.filemanger.ui.reader.TextReaderScreen
import java.io.File

private enum class Tab(val label: String) { BROWSE("Browse"), CLEAN("Clean") }

/**
 * Root Compose UI: Browse / Clean bottom tabs.
 * V0.1.1: Share tab removed (sharing lives on each file's Share action),
 * and the bar is compact (56dp, small icons/labels) for easy reach.
 */
@Composable
fun FilesApp() {
    val context = LocalContext.current
    // Permissions come first: onboarding shows on first launch and
    // whenever All Files Access is missing at open. Fully-granted
    // returning users go straight to Browse; the Browse grant card
    // remains as fallback if access is revoked after skipping.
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

    val textFile = openTextFile
    if (textFile != null) {
        TextReaderScreen(file = textFile, onBack = { openTextFile = null })
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar(modifier = Modifier.height(56.dp)) {
                NavigationBarItem(
                    selected = tab == Tab.BROWSE,
                    onClick = { tab = Tab.BROWSE },
                    icon = {
                        Icon(
                            Icons.Filled.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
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
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    label = { Text("Clean", style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (tab) {
                Tab.BROWSE -> BrowseScreen(onOpenTextFile = { openTextFile = it })
                Tab.CLEAN -> CleanScreen()
            }
        }
    }
}

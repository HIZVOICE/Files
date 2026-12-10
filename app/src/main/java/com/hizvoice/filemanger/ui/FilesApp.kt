package com.hizvoice.filemanger.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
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
import com.hizvoice.filemanger.ui.browse.BrowseScreen
import com.hizvoice.filemanger.ui.clean.CleanScreen
import com.hizvoice.filemanger.ui.reader.TextReaderScreen
import com.hizvoice.filemanger.ui.share.ShareScreen
import java.io.File

private enum class Tab(val label: String) { CLEAN("Clean"), BROWSE("Browse"), SHARE("Share") }

/** Root Compose UI: Clean / Browse / Share bottom tabs. */
@Composable
fun FilesApp() {
    var tab by remember { mutableStateOf(Tab.BROWSE) }
    var openTextFile by remember { mutableStateOf<File?>(null) }

    val textFile = openTextFile
    if (textFile != null) {
        TextReaderScreen(file = textFile, onBack = { openTextFile = null })
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == Tab.CLEAN,
                    onClick = { tab = Tab.CLEAN },
                    icon = { Icon(Icons.Filled.CleaningServices, contentDescription = null) },
                    label = { Text("Clean") }
                )
                NavigationBarItem(
                    selected = tab == Tab.BROWSE,
                    onClick = { tab = Tab.BROWSE },
                    icon = { Icon(Icons.Filled.Folder, contentDescription = null) },
                    label = { Text("Browse") }
                )
                NavigationBarItem(
                    selected = tab == Tab.SHARE,
                    onClick = { tab = Tab.SHARE },
                    icon = { Icon(Icons.Filled.Share, contentDescription = null) },
                    label = { Text("Share") }
                )
            }
        }
    ) { padding ->
        androidx.compose.foundation.layout.Box(modifier = Modifier.padding(padding)) {
            when (tab) {
                Tab.CLEAN -> CleanScreen()
                Tab.BROWSE -> BrowseScreen(onOpenTextFile = { openTextFile = it })
                Tab.SHARE -> ShareScreen()
            }
        }
    }
}

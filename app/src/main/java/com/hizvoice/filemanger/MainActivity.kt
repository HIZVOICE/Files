package com.hizvoice.filemanger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.ui.FilesApp
import com.hizvoice.filemanger.ui.theme.FilesTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // V0.1.4: theme state lives here so Settings changes apply
            // app-wide immediately (state -> FilesTheme recomposes).
            var themeMode by remember { mutableStateOf(Settings.themeMode(this)) }
            var dynamicColor by remember { mutableStateOf(Settings.dynamicColor(this)) }
            FilesTheme(themeMode = themeMode, dynamicColor = dynamicColor) {
                FilesApp(
                    themeMode = themeMode,
                    dynamicColor = dynamicColor,
                    onThemeModeChange = { mode ->
                        themeMode = mode
                        Settings.setThemeMode(this, mode)
                    },
                    onDynamicColorChange = { enabled ->
                        dynamicColor = enabled
                        Settings.setDynamicColor(this, enabled)
                    }
                )
            }
        }
    }
}

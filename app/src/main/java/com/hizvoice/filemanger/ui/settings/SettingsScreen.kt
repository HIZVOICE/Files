package com.hizvoice.filemanger.ui.settings

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.ReleaseNotes
import com.hizvoice.filemanger.data.UpdateChecker
import java.io.File
import com.hizvoice.filemanger.data.DualStart
import com.hizvoice.filemanger.data.LeftTab
import com.hizvoice.filemanger.data.MenuStyle
import com.hizvoice.filemanger.data.ThemeMode
import com.hizvoice.filemanger.root.RootShell
import com.hizvoice.filemanger.ui.terminal.AdbManager
import com.hizvoice.filemanger.ui.terminal.AdbPairNotification
import com.hizvoice.filemanger.ui.components.PillButton
import com.hizvoice.filemanger.tasks.rememberNotificationGate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings — opened from the Browse top ⋮ sheet.
 * Theme mode (System / Light / Dark / Pure black) + Dynamic colour toggle,
 * applied immediately and persisted via Settings.
 */
@Composable
fun SettingsScreen(
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    reduceEffects: Boolean = false,
    onReduceEffectsChange: (Boolean) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val withNotificationPermission = rememberNotificationGate()
    var showHidden by remember { mutableStateOf(Settings.showHidden(context)) }
    // V1.0.3: root mode — enabling runs the su grant check first;
    // the toggle only sticks when root actually answers uid=0.
    var rootEnabled by remember { mutableStateOf(Settings.rootEnabled(context)) }
    var rootChecking by remember { mutableStateOf(false) }
    var rootMessage by remember { mutableStateOf<String?>(null) }
    // V1.4.3: pin Tools as a bottom tab (default off; FilesApp
    // re-syncs the bar/route when Settings closes).
    var leftTab by remember { mutableStateOf(Settings.leftTab(context)) }
    var dualStart by remember { mutableStateOf(Settings.dualStart(context)) }
    var adbPaired by remember { mutableStateOf(AdbManager.isPaired(context)) }
    var adbAuto by remember { mutableStateOf(Settings.adbAutoReconnect(context)) }
    var adbPairPort by remember { mutableStateOf("") }
    var adbPairCode by remember { mutableStateOf("") }
    var adbMessage by remember { mutableStateOf<String?>(null) }
    var adbBusy by remember { mutableStateOf(false) }
    var toolsTabPinned by remember { mutableStateOf(Settings.toolsTabPinned(context)) }
    // V1.5.17: option-menu style (Pill default / Radial).
    var menuStyle by remember { mutableStateOf(Settings.menuStyle(context)) }
    // V1.5.13 update checker state (manual, one check per tap).
    var updateChecking by remember { mutableStateOf(false) }
    var updateMessage by remember { mutableStateOf<String?>(null) }
    var updateAvailable by remember { mutableStateOf<UpdateChecker.ReleaseInfo?>(null) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf<Float?>(null) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var autoUpdate by remember { mutableStateOf(Settings.autoUpdateCheck(context)) }
    var trashRetention by remember {
        mutableStateOf(Settings.trashRetentionDays(context))
    }

    fun checkForUpdates() {
        if (updateChecking || updateDownloading) return
        updateChecking = true
        Settings.setLastUpdateCheckMs(context, System.currentTimeMillis())
        updateMessage = "Checking GitHub Releases…"
        updateAvailable = null
        downloadedApk = null
        scope.launch {
            when (val result = UpdateChecker.check(context)) {
                is UpdateChecker.Result.UpToDate ->
                    updateMessage = "Files is up to date (latest ${result.latestVersion})."
                is UpdateChecker.Result.Available -> {
                    updateAvailable = result.info
                    updateMessage = "Files ${result.info.version} is available."
                }
                is UpdateChecker.Result.Error -> updateMessage = result.message
            }
            updateChecking = false
        }
    }

    fun downloadUpdate() {
        val info = updateAvailable ?: return
        if (updateDownloading) return
        updateDownloading = true
        updateProgress = null
        updateMessage = "Downloading Files ${info.version}…"
        scope.launch {
            try {
                val apk = UpdateChecker.download(context, info) { done, total ->
                    updateProgress = if (total > 0) done.toFloat() / total else null
                }
                downloadedApk = apk
                updateMessage = "Downloaded ${apk.name}. Tap Install to update."
            } catch (e: Throwable) {
                updateMessage = e.message ?: "Download failed — try again."
            }
            updateDownloading = false
        }
    }

    fun installUpdate() {
        val apk = downloadedApk ?: return
        if (!Permissions.canInstallUnknownApps(context)) {
            updateMessage = "Allow Files to install unknown apps, then tap Install again."
            context.startActivity(Permissions.installUnknownAppsIntent(context))
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", apk
            )
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_ACTIVITY_NEW_TASK
                    )
                }
            )
        } catch (_: Throwable) {
            updateMessage = "Could not open the installer for ${apk.name}."
        }
    }

    fun setRoot(enabled: Boolean) {
        if (rootChecking) return
        if (!enabled) {
            rootEnabled = false
            Settings.setRootEnabled(context, false)
            RootShell.reset()
            rootMessage = "Root mode off — protected paths are inaccessible again."
            return
        }
        if (rootChecking) return
        rootChecking = true
        rootMessage = "Checking root — approve the prompt from your root manager…"
        scope.launch {
            val check = withContext(Dispatchers.IO) { RootShell.checkRootDetailed() }
            rootChecking = false
            if (check.granted) {
                rootEnabled = true
                Settings.setRootEnabled(context, true)
                rootMessage = "Root granted (${check.detail}). The Root tab is now in the bottom bar."
            } else {
                rootEnabled = false
                Settings.setRootEnabled(context, false)
                rootMessage = "Root not available — grant Files in your root manager, then try again. (${check.detail})"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Column {
                Text(
                    "Settings",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Appearance, files, tabs and updates",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingsSectionHeader("Appearance", Icons.Filled.Palette)
        Spacer(modifier = Modifier.height(8.dp))

        // V1.5.35: Default | Dark | AMOLED pill choices
        // (Dual Pane theme name gone; choice migrates to Dark).
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                label = if (themeMode == ThemeMode.SYSTEM) "Default \u2713" else "Default",
                onClick = { onThemeModeChange(ThemeMode.SYSTEM) },
                modifier = Modifier.weight(1f),
                filled = themeMode == ThemeMode.SYSTEM
            )
            PillButton(
                label = if (themeMode == ThemeMode.DARK) "Dark \u2713" else "Dark",
                onClick = { onThemeModeChange(ThemeMode.DARK) },
                modifier = Modifier.weight(1f),
                filled = themeMode == ThemeMode.DARK
            )
            PillButton(
                label = if (themeMode == ThemeMode.AMOLED) "AMOLED \u2713" else "AMOLED",
                onClick = { onThemeModeChange(ThemeMode.AMOLED) },
                modifier = Modifier.weight(1f),
                filled = themeMode == ThemeMode.AMOLED
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onDynamicColorChange(!dynamicColor) }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                SettingsIconChip(Icons.Filled.Palette)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Dynamic colour", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Wallpaper colours (Android 12+)",
                        style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = dynamicColor,
                    onCheckedChange = onDynamicColorChange
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingsSectionHeader("Files", Icons.Filled.Folder)
        Spacer(modifier = Modifier.height(8.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        showHidden = !showHidden
                        Settings.setShowHidden(context, showHidden)
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                SettingsIconChip(Icons.Filled.Visibility)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Show hidden files", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Dot files and hidden folders everywhere",
                        style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = showHidden,
                    onCheckedChange = {
                        showHidden = it
                        Settings.setShowHidden(context, it)
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // V1.5.15: category tiles rearrange by long-press drag
        // on Browse home; this resets that saved order.
        var categoryOrderMessage by remember { mutableStateOf<String?>(null) }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    "Category order",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    "Long-press a tile on Browse and drag to rearrange.",
                    style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                PillButton(
                    label = "Reset category order",
                    onClick = {
                        Settings.resetCategoryOrder(context)
                        categoryOrderMessage =
                            "Category order reset to default."
                    }
                )
                categoryOrderMessage?.let { message ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // V1.5.17: per-file/folder option menu style. Pill is
        // the floating bar above the tab bar; Radial rings the
        // actions around the file thumbnail. Applies everywhere
        // the menu opens (Browse, categories, search, Recent,
        // Bookmarks) from the next menu opened.
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text(
                    "Menu style",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                )
                ThemeModeRow(
                    label = "Pill",
                    supporting = "Floating bar (default)",
                    selected = menuStyle == MenuStyle.PILL,
                    onClick = {
                        menuStyle = MenuStyle.PILL
                        Settings.setMenuStyle(context, MenuStyle.PILL)
                    }
                )
                ThemeModeRow(
                    label = "Radial",
                    supporting = "Ring around the file; Delete separate",
                    selected = menuStyle == MenuStyle.RADIAL,
                    onClick = {
                        menuStyle = MenuStyle.RADIAL
                        Settings.setMenuStyle(context, MenuStyle.RADIAL)
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingsSectionHeader("Tabs", Icons.Filled.Tab)
        Spacer(modifier = Modifier.height(8.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        toolsTabPinned = !toolsTabPinned
                        Settings.setToolsTabPinned(context, toolsTabPinned)
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                SettingsIconChip(Icons.Filled.PushPin)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Pin Dev tab", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Dev in the bottom bar (off: Browse ⋮ menu)",
                        style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = toolsTabPinned,
                    onCheckedChange = {
                        toolsTabPinned = it
                        Settings.setToolsTabPinned(context, it)
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text("Left tab", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
                Text("Left slot of the bottom bar",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp))
                ThemeModeRow("Recent", "Latest files (default)",
                    leftTab == LeftTab.RECENT) {
                    leftTab = LeftTab.RECENT; Settings.setLeftTab(context, leftTab) }
                ThemeModeRow("Terminal", "Terminal with bundled adb",
                    leftTab == LeftTab.CMD) {
                    leftTab = LeftTab.CMD; Settings.setLeftTab(context, leftTab) }
                ThemeModeRow("Dual Pane", "Two pages, copy/move between",
                    leftTab == LeftTab.DUAL) {
                    leftTab = LeftTab.DUAL; Settings.setLeftTab(context, leftTab) }
                ThemeModeRow("Root", "Browse from / (needs root on)",
                    leftTab == LeftTab.ROOT) {
                    leftTab = LeftTab.ROOT; Settings.setLeftTab(context, leftTab) }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text("Dual Pane start", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
                ThemeModeRow("Internal storage", "Both panes Internal (default)",
                    dualStart == DualStart.INTERNAL) {
                    dualStart = DualStart.INTERNAL; Settings.setDualStart(context, dualStart) }
                ThemeModeRow("Root + Internal", "Left /, right Internal",
                    dualStart == DualStart.ROOT) {
                    dualStart = DualStart.ROOT; Settings.setDualStart(context, dualStart) }
                ThemeModeRow("Last folders", "Where you left each pane",
                    dualStart == DualStart.LAST) {
                    dualStart = DualStart.LAST; Settings.setDualStart(context, dualStart) }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingsSectionHeader("Terminal / ADB", Icons.Filled.Terminal)
        Spacer(modifier = Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    if (adbPaired) "adb: paired (remembered)" else "adb: not paired",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    "Hidden in Terminal — type adb there. " +
                        "Non-root only; root users ignore this.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Pair once in Wireless debugging. Use the " +
                        "pairing port + 6-digit code from that dialog.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                PillButton(
                    label = "Pair from notification",
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        withNotificationPermission {
                            AdbPairNotification.show(context)
                            adbMessage = "Notification shown — open Wireless " +
                                "debugging pairing, pull down the shade, " +
                                "type the code in the Files notification."
                            // Find the pairing port in the background
                            // so only the code is needed.
                            AdbManager.discoverPairingPort(context) { port ->
                                if (port != null) {
                                    adbPairPort = port.toString()
                                    AdbPairNotification.show(context)
                                }
                            }
                        }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    adbPairPort, { adbPairPort = it.filter { c -> c.isDigit() } },
                    label = { Text("Pairing port only (e.g. 37123)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    adbPairCode, { adbPairCode = it.filter { c -> c.isDigit() } },
                    label = { Text("6-digit pairing code") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        label = "Pair",
                        filled = true,
                        enabled = !adbBusy && adbPairPort.isNotBlank() &&
                            adbPairCode.length == 6,
                        onClick = {
                            adbBusy = true; adbMessage = "Pairing…"
                            scope.launch {
                                val out = withContext(Dispatchers.IO) {
                                    AdbManager.pair(
                                        context, "127.0.0.1:$adbPairPort", adbPairCode
                                    )
                                }
                                adbPaired = AdbManager.isPaired(context)
                                adbMessage = out
                                if (adbPaired) {
                                    AdbManager.discoverAndConnect(context) {
                                        adbMessage = it
                                    }
                                }
                                adbBusy = false
                            }
                        }
                    )
                    PillButton(
                        label = "Connect now",
                        enabled = !adbBusy && adbPaired,
                        onClick = {
                            adbMessage = "Connecting…"
                            AdbManager.discoverAndConnect(context) {
                                adbMessage = it
                            }
                        }
                    )
                    PillButton(
                        label = "Forget",
                        destructive = true,
                        enabled = !adbBusy && adbPaired,
                        onClick = {
                            adbBusy = true
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    AdbManager.forget(context)
                                }
                                adbPaired = false
                                adbMessage = "adb pairing forgotten."
                                adbBusy = false
                            }
                        }
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable {
                            adbAuto = !adbAuto
                            Settings.setAdbAutoReconnect(context, adbAuto)
                        }
                        .padding(vertical = 8.dp)
                ) {
                    SettingsIconChip(Icons.Filled.Sync)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-reconnect", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Reconnect remembered adb in Terminal",
                            style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = adbAuto,
                        onCheckedChange = {
                            adbAuto = it
                            Settings.setAdbAutoReconnect(context, it)
                        }
                    )
                }
                adbMessage?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingsSectionHeader("Root", Icons.Filled.Lock)
        Spacer(modifier = Modifier.height(8.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { setRoot(!rootEnabled) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    SettingsIconChip(Icons.Filled.Lock)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Root access", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Protected paths with su. Can delete system files — careful.",
                            style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = rootEnabled,
                        onCheckedChange = { setRoot(it) },
                        enabled = !rootChecking
                    )
                }
                rootMessage?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingsSectionHeader("Recycle Bin", Icons.Filled.Delete)
        Spacer(modifier = Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text("Keep deleted items for", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
                Text("Auto-delete from next app start.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp))
                listOf(7, 15, 30).forEach { days ->
                    ThemeModeRow(
                        "$days days",
                        if (days == 15) "Default" else "Auto-delete after $days days",
                        trashRetention == days
                    ) {
                        trashRetention = days
                        Settings.setTrashRetentionDays(context, days)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingsSectionHeader("About", Icons.Filled.Info)
        Spacer(modifier = Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("Files 1.5.45", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "com.hizvoice.filemanger — open-source file manager by Hizvoice",
                    style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Video/audio playback uses LibVLC 3.6.5 by " +
                        "the VideoLAN team (videolan.org), " +
                        "licensed under the GNU Lesser General " +
                        "Public License v2.1 (LGPL-2.1). " +
                        "LibVLC source: code.videolan.org/videolan/vlc",
                    style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Archives use real 7-Zip (7zz) by Igor Pavlov " +
                        "(7-zip.org), source github.com/ip7z/7zip, " +
                        "licensed under GNU LGPL v2.1 or later with " +
                        "the unRAR restriction for RAR code. " +
                        "Bundled adb (platform-tools, Apache-2.0) " +
                        "and libtorrent (BSD) also included.",
                    style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Dev Kitchen workflow inspired by MIO-KITCHEN " +
                        "by ColdWindScholar (github.com/" +
                        "ColdWindScholar/MIO-KITCHEN-SOURCE); " +
                        "Files' Kitchen is its own implementation. " +
                        "Native repack tools built in CI from " +
                        "upstream sources: erofs-tools by sekaiacg " +
                    "(extract.erofs + mkfs.erofs, GPL-2.0), " +
                        "e2fsprogs (GPL-2.0), dtc (GPL-2.0), " +
                        "MagiskBoot by topjohnwu (GPL-3.0), " +
                    "lpmake/lpunpack from AOSP partition_tools " +
                    "(Apache-2.0, via itsNileshHere/android-lptools), " +
                    "e2fsdroid and fastboot from AOSP (static arm64 " +
                    "builds by lzhiyong/android-sdk-tools, Apache-2.0). " +
                    "AVB signing is Files' own Kotlin avbtool " +
                    "subset using the public AOSP test key " +
                    "(external/avb, Apache-2.0).",
                    style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable {
                            autoUpdate = !autoUpdate
                            Settings.setAutoUpdateCheck(context, autoUpdate)
                        }
                        .padding(vertical = 8.dp)
                ) {
                    SettingsIconChip(Icons.Filled.Refresh)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Check for updates automatically",
                            style = MaterialTheme.typography.bodyLarge)
                        Text("On start, every 12 hours max",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = autoUpdate,
                        onCheckedChange = {
                            autoUpdate = it
                            Settings.setAutoUpdateCheck(context, it)
                        }
                    )
                }
                PillButton(
                    label = if (updateChecking) "Checking…" else "Check now",
                    filled = true,
                    enabled = !updateChecking && !updateDownloading,
                    onClick = { checkForUpdates() }
                )
                updateMessage?.let { message ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
                updateAvailable?.let { info ->
                    if (info.notes.isNotBlank()) {
                        // V1.5.15: render release notes as clean
                        // headings/bullets, never raw markdown.
                        Spacer(modifier = Modifier.height(8.dp))
                        ReleaseNotes.parse(info.notes).forEach { block ->
                            when (block) {
                                is ReleaseNotes.Block.Heading -> {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        block.text,
                                        style = MaterialTheme
                                            .typography.titleSmall
                                    )
                                }
                                is ReleaseNotes.Block.Bullet -> Text(
                                    "•  " + block.text,
                                    style = MaterialTheme
                                        .typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        start = 8.dp, top = 4.dp
                                    )
                                )
                                is ReleaseNotes.Block.Paragraph -> Text(
                                    block.text,
                                    style = MaterialTheme
                                        .typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    if (downloadedApk == null) {
                        Button(
                            onClick = { downloadUpdate() },
                            enabled = !updateDownloading
                        ) {
                            Text(
                                if (updateDownloading) "Downloading…"
                                else "Download Files ${info.version}"
                            )
                        }
                    } else {
                        Button(onClick = { installUpdate() }) {
                            Text("Install Files ${info.version}")
                        }
                    }
                }
                if (updateDownloading) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val progress = updateProgress
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** V1.5.34 Settings makeover (Hizvoice: ours looked bad
 *  beside clean reference rows): section header with icon
 *  chip, grouped low-surface cards, short subtitles, and
 *  choice rows as full-width pills with a check. Every
 *  setting and handler is the same as before. */
@Composable
private fun SettingsSectionHeader(title: String, icon: ImageVector) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
    ) {
        SettingsIconChip(icon)
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun SettingsIconChip(icon: ImageVector) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .padding(end = 10.dp)
            .size(36.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(19.dp)
        )
    }
}

/** Choice row: one clean pill, label + short supporting
 *  text, check on the selected one. Tap anywhere. */
@Composable
private fun ThemeModeRow(
    label: String,
    supporting: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh
            )
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.Bold else null,
                color = if (selected)
                    MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface
            )
            if (supporting.isNotBlank()) Text(
                supporting,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (selected) Icon(
            Icons.Filled.Check,
            contentDescription = "Selected",
            tint = MaterialTheme.colorScheme.primary
        )
    }
}

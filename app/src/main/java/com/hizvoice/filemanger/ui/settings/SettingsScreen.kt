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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("Appearance", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))

        // V1.5.26: whole-UI themes with live preview cards.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ThemePreviewCard("Files Classic", "Default, follows phone",
                    themeMode == ThemeMode.SYSTEM, Modifier.weight(1f),
                    listOf(Color(0xFFF6F5FA), Color(0xFFDCE2FF)), Color.White, Color(0xFF4C5ED9)
                ) { onThemeModeChange(ThemeMode.SYSTEM) }
                ThemePreviewCard("Liquid Glass Light", "Real frosted glass",
                    themeMode == ThemeMode.LIQUID_GLASS_LIGHT, Modifier.weight(1f),
                    listOf(Color(0xFFBFD9FF), Color(0xFFF2C9FF), Color(0xFFB8F1E2)),
                    Color.White.copy(alpha = 0.62f), Color(0xFF4C5ED9)
                ) { onThemeModeChange(ThemeMode.LIQUID_GLASS_LIGHT) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ThemePreviewCard("Liquid Glass Dark", "Real frosted glass",
                    themeMode == ThemeMode.LIQUID_GLASS_DARK, Modifier.weight(1f),
                    listOf(Color(0xFF14213D), Color(0xFF3B2A63), Color(0xFF0E3A3A)),
                    Color.White.copy(alpha = 0.22f), Color(0xFFB7C2FF)
                ) { onThemeModeChange(ThemeMode.LIQUID_GLASS_DARK) }
                ThemePreviewCard("AMOLED Black", "True black, battery saver",
                    themeMode == ThemeMode.PURE_BLACK, Modifier.weight(1f),
                    listOf(Color.Black, Color(0xFF111116)), Color(0xFF1A1A20), Color(0xFFB7C2FF)
                ) { onThemeModeChange(ThemeMode.PURE_BLACK) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ThemePreviewCard("Liquid Glass Auto", "Glass follows phone",
                    themeMode == ThemeMode.LIQUID_GLASS, Modifier.weight(1f),
                    listOf(Color(0xFF8FB7FF), Color(0xFF2A3247)), Color.White.copy(alpha = 0.45f), Color.White
                ) { onThemeModeChange(ThemeMode.LIQUID_GLASS) }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                ThemeModeRow("Light", "Classic, always light",
                    themeMode == ThemeMode.LIGHT) { onThemeModeChange(ThemeMode.LIGHT) }
                ThemeModeRow("Dark", "Classic, always dark",
                    themeMode == ThemeMode.DARK) { onThemeModeChange(ThemeMode.DARK) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { onReduceEffectsChange(!reduceEffects) }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Reduce effects", style = MaterialTheme.typography.bodyLarge)
                        Text("Glass without blur or press morph — smoother on camellia",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = reduceEffects, onCheckedChange = onReduceEffectsChange)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onDynamicColorChange(!dynamicColor) }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Dynamic colour", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Use wallpaper colours (Material You, Android 12+)",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(
                    checked = dynamicColor,
                    onCheckedChange = onDynamicColorChange
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("Files", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        showHidden = !showHidden
                        Settings.setShowHidden(context, showHidden)
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Show hidden files", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Show dot files and hidden folders in Browse, Recent, Search and Categories",
                        style = MaterialTheme.typography.bodySmall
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

        Spacer(modifier = Modifier.height(12.dp))

        // V1.5.15: category tiles rearrange by long-press drag
        // on Browse home; this resets that saved order.
        var categoryOrderMessage by remember { mutableStateOf<String?>(null) }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    "Category order",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    "Long-press a category tile on Browse and drag " +
                        "to rearrange. The order is saved.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    Settings.resetCategoryOrder(context)
                    categoryOrderMessage =
                        "Category order reset to default."
                }) {
                    Text("Reset category order")
                }
                categoryOrderMessage?.let { message ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // V1.5.17: per-file/folder option menu style. Pill is
        // the floating bar above the tab bar; Radial rings the
        // actions around the file thumbnail. Applies everywhere
        // the menu opens (Browse, categories, search, Recent,
        // Bookmarks) from the next menu opened.
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text(
                    "Menu style",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(
                        horizontal = 16.dp, vertical = 4.dp
                    )
                )
                ThemeModeRow(
                    label = "Pill",
                    supporting = "Floating bar above the tab bar (default)",
                    selected = menuStyle == MenuStyle.PILL,
                    onClick = {
                        menuStyle = MenuStyle.PILL
                        Settings.setMenuStyle(context, MenuStyle.PILL)
                    }
                )
                ThemeModeRow(
                    label = "Radial",
                    supporting = "Circular menu around the file thumbnail; Delete separate at the bottom",
                    selected = menuStyle == MenuStyle.RADIAL,
                    onClick = {
                        menuStyle = MenuStyle.RADIAL
                        Settings.setMenuStyle(context, MenuStyle.RADIAL)
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("Tabs", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        toolsTabPinned = !toolsTabPinned
                        Settings.setToolsTabPinned(context, toolsTabPinned)
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Pin Dev tab", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Show Dev in the bottom bar. Off: Dev opens from the Browse ⋮ menu.",
                        style = MaterialTheme.typography.bodySmall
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

        Spacer(modifier = Modifier.height(12.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text("Left tab", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                Text("Bottom bar left slot. Browse stays middle/default, Clean unchanged." +
                    if (rootEnabled) " Root is on — Terminal or Dual Pane suits root work." else "",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp))
                ThemeModeRow("Recent", "Latest files (default, best non-root)",
                    leftTab == LeftTab.RECENT) {
                    leftTab = LeftTab.RECENT; Settings.setLeftTab(context, leftTab) }
                ThemeModeRow("Terminal", "Black-box terminal with bundled adb",
                    leftTab == LeftTab.CMD) {
                    leftTab = LeftTab.CMD; Settings.setLeftTab(context, leftTab) }
                ThemeModeRow("Dual Pane", "MT-style left/right pages, copy/move between",
                    leftTab == LeftTab.DUAL) {
                    leftTab = LeftTab.DUAL; Settings.setLeftTab(context, leftTab) }
                ThemeModeRow("Root", "Browse from / (needs root mode on; falls back to Recent when off)",
                    leftTab == LeftTab.ROOT) {
                    leftTab = LeftTab.ROOT; Settings.setLeftTab(context, leftTab) }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text("Dual Pane start", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                ThemeModeRow("Internal storage", "Both panes start in Internal (default)",
                    dualStart == DualStart.INTERNAL) {
                    dualStart = DualStart.INTERNAL; Settings.setDualStart(context, dualStart) }
                ThemeModeRow("Root + Internal", "Left pane / when root granted, right Internal",
                    dualStart == DualStart.ROOT) {
                    dualStart = DualStart.ROOT; Settings.setDualStart(context, dualStart) }
                ThemeModeRow("Last folders", "Reopen each pane where you left it",
                    dualStart == DualStart.LAST) {
                    dualStart = DualStart.LAST; Settings.setDualStart(context, dualStart) }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("Terminal / ADB", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    if (adbPaired) "adb: paired (remembered)" else "adb: not paired",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    "adb is bundled hidden in Terminal — type adb commands there. " +
                        "Pairing is only for non-root use; with root you can ignore this. " +
                        "Pair once: Developer options → Wireless debugging → " +
                        "Pair device with pairing code. Enter ONLY the pairing port " +
                        "shown in that pairing dialog (not the connect port on the " +
                        "main Wireless debugging screen) and the 6-digit code. " +
                        "After reboot, turn Wireless debugging ON and Files " +
                        "reconnects itself — no code again.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Easiest: tap Pair from notification, open the pairing " +
                        "dialog, pull down the shade and type the 6-digit " +
                        "code in the Files notification — no app switching. " +
                        "The fields below are the fallback.",
                    style = MaterialTheme.typography.bodySmall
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-reconnect", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "When Terminal opens, reconnect remembered adb automatically.",
                            style = MaterialTheme.typography.bodySmall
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

        Spacer(modifier = Modifier.height(16.dp))
        Text("Root", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { setRoot(!rootEnabled) }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Root access", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Browse protected paths (/, /sys/fs/pstore, /data/adb) with su. " +
                                "Off by default; enabling adds a Root tab to the bottom bar. Root can read and delete system files — use for pstore copies and debugging.",
                            style = MaterialTheme.typography.bodySmall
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
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("Recycle Bin", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text("Keep deleted items for", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                Text("Countdowns recompute at once. Auto-delete applies " +
                    "from the next app start — restore anything older " +
                    "than the new choice that you want to keep.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp))
                listOf(7, 15, 30).forEach { days ->
                    ThemeModeRow(
                        "$days days",
                        if (days == 15) "Default" else "Deleted items auto-delete after $days days",
                        trashRetention == days
                    ) {
                        trashRetention = days
                        Settings.setTrashRetentionDays(context, days)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("About", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Files 1.5.30", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "com.hizvoice.filemanger — open-source file manager by Hizvoice",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Video/audio playback uses LibVLC 3.6.5 by " +
                        "the VideoLAN team (videolan.org), " +
                        "licensed under the GNU Lesser General " +
                        "Public License v2.1 (LGPL-2.1). " +
                        "LibVLC source: code.videolan.org/videolan/vlc",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Archives use real 7-Zip (7zz) by Igor Pavlov " +
                        "(7-zip.org), source github.com/ip7z/7zip, " +
                        "licensed under GNU LGPL v2.1 or later with " +
                        "the unRAR restriction for RAR code. " +
                        "Bundled adb (platform-tools, Apache-2.0) " +
                        "and libtorrent (BSD) also included.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable {
                            autoUpdate = !autoUpdate
                            Settings.setAutoUpdateCheck(context, autoUpdate)
                        }
                        .padding(vertical = 8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Check for updates automatically",
                            style = MaterialTheme.typography.bodyLarge)
                        Text("On app start, at most every 12 hours, " +
                            "from GitHub Releases. Off = manual only.",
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
                OutlinedButton(
                    onClick = { checkForUpdates() },
                    enabled = !updateChecking && !updateDownloading
                ) {
                    Text(if (updateChecking) "Checking…" else "Check now")
                }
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
                    Spacer(modifier = Modifier.height(12.dp))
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
                    Spacer(modifier = Modifier.height(12.dp))
                    val progress = updateProgress
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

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
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.padding(start = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(supporting, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ThemePreviewCard(
    label: String, supporting: String, selected: Boolean,
    modifier: Modifier, backdrop: List<Color>, card: Color,
    accent: Color, onClick: () -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier.clip(shape)
            .background(Brush.linearGradient(backdrop))
            .border(if (selected) 2.dp else 1.dp,
                if (selected) accent else Color.White.copy(alpha = 0.45f), shape)
            .clickable { onClick() }.padding(12.dp)
    ) {
        Box(Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(14.dp))
            .background(card)
            .border(1.dp, Color.White.copy(alpha = 0.65f), RoundedCornerShape(14.dp))) {
            Box(Modifier.padding(8.dp).size(width = 44.dp, height = 8.dp)
                .clip(RoundedCornerShape(50)).background(accent))
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Text(supporting, style = MaterialTheme.typography.bodySmall)
            }
            if (selected) Text("✓", color = accent, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(50))
            .background(card)
            .border(1.dp, Color.White.copy(alpha = 0.55f), RoundedCornerShape(50)))
    }
}

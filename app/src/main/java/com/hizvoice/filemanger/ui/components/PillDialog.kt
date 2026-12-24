package com.hizvoice.filemanger.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.ui.theme.glassEdge

/**
 * V1.5.30: THE dialog. Every former plain Android AlertDialog in
 * the app renders through here instead: a word-pill sheet rising
 * from the bottom (thumb zone), themed by the active Files theme
 * (Classic / Liquid Glass / AMOLED all flow through
 * MaterialTheme.colorScheme + glassEdge), never the stock
 * centered Android dialog box. Call sites keep the exact
 * AlertDialog parameter shape (title / text / confirmButton /
 * dismissButton, all word pills already) so behaviour, wording
 * and handlers are unchanged — only the container changed.
 * Height is capped below the status bar and the action pills
 * stay pinned at the bottom; tall bodies scroll inside their
 * own text slot as before.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesFilesAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null
) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.glassEdge(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            if (icon != null) {
                icon()
                Spacer(modifier = Modifier.height(12.dp))
            }
            if (title != null) {
                androidx.compose.material3.ProvideTextStyle(
                    value = MaterialTheme.typography.titleLarge
                ) { title() }
                Spacer(modifier = Modifier.height(12.dp))
            }
            if (text != null) {
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    androidx.compose.material3.ProvideTextStyle(
                        value = MaterialTheme.typography.bodyMedium
                    ) { text() }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)
            ) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
}

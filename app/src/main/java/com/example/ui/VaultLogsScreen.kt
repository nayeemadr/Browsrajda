package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.LogLine
import com.example.model.VaultAccount
import com.example.storage.TotpCodeGenerator
import com.example.ui.theme.DeepSpaceBg
import com.example.ui.theme.DeepSpaceCard
import com.example.ui.theme.DeepSpaceCardBorder
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.NeonRed
import com.example.ui.theme.SolarOrange
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
fun VaultLogsScreen(
    accounts: List<VaultAccount>,
    logs: List<LogLine>,
    onExportXlsx: () -> Unit,
    onShareXlsx: () -> Unit,
    onClearVault: () -> Unit,
    onBackToBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler { onBackToBrowser() }

    val context = LocalContext.current
    var showVaultTab by remember { mutableStateOf(true) }
    var logFilterSlot by remember { mutableIntStateOf(-1) }
    var confirmClearDialog by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (isActive) {
            delay(1000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val copyToClipboard = remember(context) {
        { label: String, text: String ->
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, text))
            Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DeepSpaceBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(DeepSpaceCard)
                .border(1.dp, DeepSpaceCardBorder, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SubSegmentButton(
                label = "Saved Vault (${accounts.size})",
                selected = showVaultTab,
                onClick = { showVaultTab = true },
                modifier = Modifier
                    .weight(1f)
                    .testTag("segment_vault"),
            )
            SubSegmentButton(
                label = "Live Logs (${logs.size})",
                selected = !showVaultTab,
                onClick = { showVaultTab = false },
                modifier = Modifier
                    .weight(1f)
                    .testTag("segment_logs"),
            )
        }

        if (showVaultTab) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VaultActionButton(
                    icon = Icons.Default.Download,
                    label = stringResource(R.string.download_xlsx_btn),
                    gradient = if (accounts.isNotEmpty()) {
                        Brush.horizontalGradient(listOf(NeonPurple, ElectricBlue))
                    } else {
                        Brush.horizontalGradient(listOf(DeepSpaceCard, DeepSpaceCard))
                    },
                    enabled = accounts.isNotEmpty(),
                    onClick = onExportXlsx,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("download_xlsx_button"),
                )
                VaultActionButton(
                    icon = Icons.Default.Share,
                    label = "Share",
                    gradient = Brush.horizontalGradient(listOf(DeepSpaceCard, DeepSpaceCard)),
                    enabled = accounts.isNotEmpty(),
                    onClick = onShareXlsx,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("share_xlsx_button"),
                )
                VaultActionButton(
                    icon = Icons.Default.DeleteSweep,
                    label = "Clear",
                    gradient = Brush.horizontalGradient(listOf(DeepSpaceCard, DeepSpaceCard)),
                    enabled = accounts.isNotEmpty(),
                    accentOverride = NeonRed,
                    onClick = { confirmClearDialog = true },
                    modifier = Modifier.testTag("clear_vault_button"),
                )
            }

            if (accounts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(DeepSpaceCard)
                        .border(1.dp, DeepSpaceCardBorder, RoundedCornerShape(14.dp))
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.vault_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Text(
                            text = stringResource(R.string.vault_empty_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("vault_accounts_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    items(accounts.reversed(), key = { "${it.phone}_${it.twoFaKey}_${it.createdAt}" }) { account ->
                        VaultAccountCard(
                            account = account,
                            nowMs = nowMs,
                            onCopy = copyToClipboard,
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(-1 to "All", 0 to "T1", 1 to "T2", 2 to "T3", 3 to "T4").forEach { (slot, label) ->
                    val selected = logFilterSlot == slot
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) NeonPurple.copy(alpha = 0.28f) else DeepSpaceCard)
                            .border(
                                width = 1.dp,
                                color = if (selected) NeonPurple else DeepSpaceCardBorder,
                                shape = RoundedCornerShape(8.dp),
                            )
                            .clickable { logFilterSlot = slot }
                            .testTag("log_filter_$label"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) TextPrimary else TextSecondary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            val filtered = remember(logs, logFilterSlot) {
                val list = if (logFilterSlot == -1) logs else logs.filter { it.tabIndex == logFilterSlot }
                list.reversed()
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(DeepSpaceCard)
                        .border(1.dp, DeepSpaceCardBorder, RoundedCornerShape(14.dp))
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No logs recorded yet",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(DeepSpaceCard)
                        .border(1.dp, DeepSpaceCardBorder, RoundedCornerShape(12.dp))
                        .padding(8.dp)
                        .testTag("live_logs_list"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filtered, key = { it.id }) { logLine ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "[${logLine.timestamp}] T${logLine.tabIndex + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = SolarOrange,
                                fontFamily = JetBrainsMonoFont,
                            )
                            Text(
                                text = logLine.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                fontFamily = JetBrainsMonoFont,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmClearDialog) {
        AlertDialog(
            onDismissRequest = { confirmClearDialog = false },
            containerColor = DeepSpaceCard,
            title = {
                Text("Clear Saved Vault?", color = TextPrimary)
            },
            text = {
                Text(
                    "Remove all ${accounts.size} saved accounts from this device vault? Existing exported XLSX files remain untouched.",
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearDialog = false
                        onClearVault()
                    },
                ) {
                    Text("Clear", color = NeonRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun VaultAccountCard(
    account: VaultAccount,
    nowMs: Long,
    onCopy: (String, String) -> Unit,
) {
    val liveCode = remember(account.twoFaKey, nowMs / 1000L) {
        TotpCodeGenerator.generateCode(account.twoFaKey, nowMs)
    }
    val secsLeft = remember(nowMs / 1000L) {
        TotpCodeGenerator.secondsRemaining(nowMs)
    }
    var copiedField by remember(account.phone, account.twoFaKey, account.createdAt) { mutableStateOf<String?>(null) }

    LaunchedEffect(copiedField) {
        if (copiedField != null) {
            delay(1500L)
            copiedField = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DeepSpaceCard)
            .border(1.dp, DeepSpaceCardBorder, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = account.phone.isNotBlank()) {
                        copiedField = "phone"
                        onCopy("Phone", account.phone)
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account.phone.ifBlank { "No phone" },
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = account.username.ifBlank { account.email },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = {
                        copiedField = "phone"
                        onCopy("Phone", account.phone)
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("copy_phone_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_phone),
                        tint = if (copiedField == "phone") NeonGreen else TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            if (liveCode != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(NeonCyan.copy(alpha = 0.14f))
                        .border(1.dp, NeonCyan.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .clickable {
                            copiedField = "totp"
                            onCopy("2FA Code", liveCode)
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("copy_totp_button"),
                ) {
                    Text(
                        text = "$liveCode (${secsLeft}s)",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (copiedField == "totp") NeonGreen else NeonCyan,
                        fontFamily = JetBrainsMonoFont,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        if (account.twoFaKey.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(DeepSpaceBg.copy(alpha = 0.7f))
                    .clickable {
                        copiedField = "2fa"
                        onCopy("2FA Key", account.twoFaKey)
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "2FA: ${account.twoFaKey}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    fontFamily = JetBrainsMonoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        copiedField = "2fa"
                        onCopy("2FA Key", account.twoFaKey)
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("copy_2fa_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_2fa),
                        tint = if (copiedField == "2fa") NeonGreen else TextSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${account.country} • ${account.createdAt}",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
            )
            Text(
                text = account.email,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun SubSegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (selected) {
                    Brush.horizontalGradient(listOf(NeonPurple.copy(alpha = 0.45f), ElectricBlue.copy(alpha = 0.45f)))
                } else {
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) TextPrimary else TextSecondary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun VaultActionButton(
    icon: ImageVector,
    label: String,
    gradient: Brush,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentOverride: Color = TextPrimary,
) {
    val contentColor = if (enabled) accentOverride else TextMuted
    Row(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(gradient)
            .border(1.dp, DeepSpaceCardBorder, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.security.GitHubApproveDialogState
import com.example.security.GitHubRepoTarget
import com.example.security.RuntimeEndpointAssembler
import com.example.ui.theme.DeepSpaceBg
import com.example.ui.theme.DeepSpaceCard
import com.example.ui.theme.DeepSpaceCardBorder
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.InterFont
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.NeonRed
import com.example.ui.theme.SolarOrange
import com.example.ui.theme.SpaceGroteskFont
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun GitHubKeyApproveDialog(
    state: GitHubApproveDialogState,
    currentDeviceHwid: String,
    onKeyInputChange: (String) -> Unit,
    onTokenInputChange: (String) -> Unit,
    onRememberTokenChange: (Boolean) -> Unit,
    onClearSavedToken: () -> Unit,
    onTargetChange: (GitHubRepoTarget) -> Unit,
    onResetTarget: () -> Unit,
    onCheckStatus: () -> Unit,
    onApproveKey: () -> Unit,
    onRevokeKey: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var tokenVisible by remember { mutableStateOf(false) }
    var showRepoConfig by remember { mutableStateOf(false) }
    val busy = state.isSubmitting || state.isCheckingStatus

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp))
                .background(DeepSpaceCard)
                .border(1.dp, Color(0x38849FFF), RoundedCornerShape(20.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(NeonGreen.copy(alpha = 0.14f))
                            .border(1.dp, NeonGreen.copy(alpha = 0.55f), RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            tint = NeonGreen,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "GitHub Key Approve",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = SpaceGroteskFont,
                        )
                        Text(
                            text = "${state.target.slug}/${state.target.filePath}",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontFamily = JetBrainsMonoFont,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("close_github_approve_dialog"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close GitHub key approval",
                        tint = TextPrimary,
                    )
                }
            }

            OutlinedTextField(
                value = state.keyInput,
                onValueChange = onKeyInputChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("github_approve_key_input"),
                enabled = !busy,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = TextPrimary,
                    fontFamily = JetBrainsMonoFont,
                ),
                label = { Text("Device ID / Key to Approve", style = MaterialTheme.typography.bodySmall) },
                placeholder = { Text("XXXX-XXXX-XXXX-XXXX-XXXX", color = TextMuted) },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = DeepSpaceBg,
                    unfocusedContainerColor = DeepSpaceBg,
                    focusedBorderColor = NeonCyan,
                    unfocusedBorderColor = DeepSpaceCardBorder,
                    focusedLabelColor = NeonCyan,
                    unfocusedLabelColor = TextSecondary,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { onKeyInputChange(currentDeviceHwid) },
                    enabled = !busy && state.keyInput.trim() != currentDeviceHwid,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .testTag("github_fill_this_device_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, DeepSpaceCardBorder),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("This Device ID", fontSize = 12.sp, color = TextPrimary)
                }

                OutlinedButton(
                    onClick = onCheckStatus,
                    enabled = !busy && state.keyInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .testTag("github_check_key_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    if (state.isCheckingStatus) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = NeonCyan,
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Checking...", fontSize = 12.sp, color = NeonCyan)
                    } else {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = NeonCyan,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Check Key", fontSize = 12.sp, color = NeonCyan)
                    }
                }
            }

            OutlinedTextField(
                value = state.tokenInput,
                onValueChange = onTokenInputChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("github_approve_token_input"),
                enabled = !busy,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = TextPrimary,
                    fontFamily = JetBrainsMonoFont,
                ),
                label = {
                    Text(
                        "GitHub Token (PAT • Contents: Read & write)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                placeholder = { Text("ghp_... or github_pat_...", color = TextMuted) },
                trailingIcon = {
                    IconButton(
                        onClick = { tokenVisible = !tokenVisible },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (tokenVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle token visibility",
                            tint = TextSecondary,
                        )
                    }
                },
                visualTransformation = if (tokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = DeepSpaceBg,
                    unfocusedContainerColor = DeepSpaceBg,
                    focusedBorderColor = NeonPurple,
                    unfocusedBorderColor = DeepSpaceCardBorder,
                    focusedLabelColor = NeonPurple,
                    unfocusedLabelColor = TextSecondary,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !busy) { onRememberTokenChange(!state.rememberToken) }
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = state.rememberToken,
                        onCheckedChange = if (!busy) onRememberTokenChange else null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = NeonPurple,
                            uncheckedColor = TextSecondary,
                        ),
                    )
                    Text(
                        text = "Save token securely",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = InterFont,
                    )
                }

                if (state.hasSavedToken) {
                    TextButton(
                        onClick = onClearSavedToken,
                        enabled = !busy,
                    ) {
                        Text("Clear Token", color = NeonRed, fontSize = 12.sp)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(DeepSpaceBg)
                    .border(1.dp, DeepSpaceCardBorder, RoundedCornerShape(12.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { showRepoConfig = !showRepoConfig }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Repo: ${state.target.slug} (${state.target.branch})",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = if (showRepoConfig) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "Toggle repository settings",
                        tint = TextSecondary,
                    )
                }

                AnimatedVisibility(visible = showRepoConfig) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = state.target.owner,
                                onValueChange = { onTargetChange(state.target.copy(owner = it)) },
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                singleLine = true,
                                label = { Text("Owner", fontSize = 11.sp) },
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = TextPrimary),
                            )
                            OutlinedTextField(
                                value = state.target.repo,
                                onValueChange = { onTargetChange(state.target.copy(repo = it)) },
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                singleLine = true,
                                label = { Text("Repository", fontSize = 11.sp) },
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = TextPrimary),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = state.target.branch,
                                onValueChange = { onTargetChange(state.target.copy(branch = it)) },
                                modifier = Modifier.weight(0.8f),
                                enabled = !busy,
                                singleLine = true,
                                label = { Text("Branch", fontSize = 11.sp) },
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = TextPrimary),
                            )
                            OutlinedTextField(
                                value = state.target.filePath,
                                onValueChange = { onTargetChange(state.target.copy(filePath = it)) },
                                modifier = Modifier.weight(1.2f),
                                enabled = !busy,
                                singleLine = true,
                                label = { Text("Key File Path", fontSize = 11.sp) },
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = TextPrimary),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = onResetTarget, enabled = !busy) {
                                Text("Reset to Default", fontSize = 12.sp, color = ElectricBlue)
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = state.statusMessage != null) {
                val msg = state.statusMessage.orEmpty()
                val accent = when {
                    state.isStatusError -> NeonRed
                    state.checkedKeyPresent == true -> NeonGreen
                    else -> SolarOrange
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = 0.12f))
                        .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (state.isStatusError) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = msg,
                            color = TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    state.lastCommitUrl?.let { commitUrl ->
                        Text(
                            text = "View commit on GitHub",
                            color = NeonCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clickable { openExternalUrl(context, commitUrl) }
                                .padding(start = 24.dp, top = 2.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onApproveKey,
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.horizontalGradient(listOf(NeonGreen, ElectricBlue)),
                            RoundedCornerShape(12.dp),
                        )
                        .testTag("github_approve_submit_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    if (state.isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color(0xFF042117),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Committing...",
                            color = Color(0xFF042117),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.CloudDone,
                            contentDescription = null,
                            tint = Color(0xFF042117),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Approve on GitHub",
                            color = Color(0xFF042117),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    }
                }

                OutlinedButton(
                    onClick = onRevokeKey,
                    enabled = !busy && state.tokenInput.isNotBlank(),
                    modifier = Modifier
                        .weight(0.65f)
                        .height(48.dp)
                        .testTag("github_revoke_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, NeonRed.copy(alpha = 0.55f)),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Revoke key",
                        tint = NeonRed,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Revoke", color = NeonRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val key = state.keyInput.trim().ifBlank { currentDeviceHwid }
                        copyKeyToClipboard(context, key)
                        val editUrl = RuntimeEndpointAssembler.buildKeyGitHubEditUrl(
                            owner = state.target.owner,
                            repo = state.target.repo,
                            branch = state.target.branch,
                            path = state.target.filePath,
                        )
                        openExternalUrl(context, editUrl)
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("github_open_edit_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DeepSpaceCardBorder),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        tint = ElectricBlue,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Edit on GitHub", fontSize = 11.sp, color = TextPrimary)
                }

                OutlinedButton(
                    onClick = {
                        val key = state.keyInput.trim().ifBlank { currentDeviceHwid }
                        copyKeyToClipboard(context, key)
                        val issueUrl = RuntimeEndpointAssembler.buildKeyIssueRequestUrl(
                            owner = state.target.owner,
                            repo = state.target.repo,
                            hwid = key,
                        )
                        openExternalUrl(context, issueUrl)
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("github_open_issue_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DeepSpaceCardBorder),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        tint = NeonPurple,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Request (Issue)", fontSize = 11.sp, color = TextPrimary)
                }
            }
        }
    }
}

private fun copyKeyToClipboard(context: Context, key: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("Device ID", key))
    Toast.makeText(context, "Device ID copied for GitHub", Toast.LENGTH_SHORT).show()
}

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, "No browser app found to open GitHub", Toast.LENGTH_SHORT).show()
    }
}

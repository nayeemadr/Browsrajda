package com.example.ui

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.engine.TabRuntimeBridge
import com.example.model.TabSlotState
import com.example.ui.theme.DeepSpaceBg
import com.example.ui.theme.DeepSpaceCard
import com.example.ui.theme.DeepSpaceCardBorder
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.NeonRed
import com.example.ui.theme.SolarOrange
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun WebGridScreen(
    tabStates: List<TabSlotState>,
    zoomedTabIndex: Int?,
    isGridVisible: Boolean,
    tabBridge: TabRuntimeBridge,
    onRunTab: (Int) -> Unit,
    onStopTab: (Int) -> Unit,
    onWipeTab: (Int) -> Unit,
    onToggleZoom: (Int) -> Unit,
    onExitZoom: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = isGridVisible && zoomedTabIndex != null) {
        onExitZoom()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        AndroidView(
            factory = {
                tabBridge.getWorkerContainer().also { container ->
                    (container.parent as? ViewGroup)?.removeView(container)
                }
            },
            modifier = Modifier
                .size(1.dp)
                .alpha(0.01f),
        )

        val gridSpacing = if (zoomedTabIndex == null) 6.dp else 0.dp

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(gridSpacing),
        ) {
            val showRow1 = zoomedTabIndex == null || zoomedTabIndex == 0 || zoomedTabIndex == 1
            val showRow2 = zoomedTabIndex == null || zoomedTabIndex == 2 || zoomedTabIndex == 3

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (showRow1) Modifier.weight(1f) else Modifier.height(0.dp)),
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
            ) {
                val w0 = if (zoomedTabIndex == null || zoomedTabIndex == 0) 1f else 1e-4f
                val w1 = if (zoomedTabIndex == null || zoomedTabIndex == 1) 1f else 1e-4f

                TabQuadrantCell(
                    slot = tabStates[0],
                    isZoomed = zoomedTabIndex == 0,
                    isHidden = zoomedTabIndex != null && zoomedTabIndex != 0,
                    tabBridge = tabBridge,
                    onRun = { onRunTab(0) },
                    onStop = { onStopTab(0) },
                    onWipe = { onWipeTab(0) },
                    onToggleZoom = { onToggleZoom(0) },
                    modifier = if (zoomedTabIndex == 1) {
                        Modifier.size(0.dp)
                    } else {
                        Modifier.weight(w0).fillMaxSize()
                    },
                )

                TabQuadrantCell(
                    slot = tabStates[1],
                    isZoomed = zoomedTabIndex == 1,
                    isHidden = zoomedTabIndex != null && zoomedTabIndex != 1,
                    tabBridge = tabBridge,
                    onRun = { onRunTab(1) },
                    onStop = { onStopTab(1) },
                    onWipe = { onWipeTab(1) },
                    onToggleZoom = { onToggleZoom(1) },
                    modifier = if (zoomedTabIndex == 0) {
                        Modifier.size(0.dp)
                    } else {
                        Modifier.weight(w1).fillMaxSize()
                    },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (showRow2) Modifier.weight(1f) else Modifier.height(0.dp)),
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
            ) {
                val w2 = if (zoomedTabIndex == null || zoomedTabIndex == 2) 1f else 1e-4f
                val w3 = if (zoomedTabIndex == null || zoomedTabIndex == 3) 1f else 1e-4f

                TabQuadrantCell(
                    slot = tabStates[2],
                    isZoomed = zoomedTabIndex == 2,
                    isHidden = zoomedTabIndex != null && zoomedTabIndex != 2,
                    tabBridge = tabBridge,
                    onRun = { onRunTab(2) },
                    onStop = { onStopTab(2) },
                    onWipe = { onWipeTab(2) },
                    onToggleZoom = { onToggleZoom(2) },
                    modifier = if (zoomedTabIndex == 3) {
                        Modifier.size(0.dp)
                    } else {
                        Modifier.weight(w2).fillMaxSize()
                    },
                )

                TabQuadrantCell(
                    slot = tabStates[3],
                    isZoomed = zoomedTabIndex == 3,
                    isHidden = zoomedTabIndex != null && zoomedTabIndex != 3,
                    tabBridge = tabBridge,
                    onRun = { onRunTab(3) },
                    onStop = { onStopTab(3) },
                    onWipe = { onWipeTab(3) },
                    onToggleZoom = { onToggleZoom(3) },
                    modifier = if (zoomedTabIndex == 2) {
                        Modifier.size(0.dp)
                    } else {
                        Modifier.weight(w3).fillMaxSize()
                    },
                )
            }
        }
    }
}

@Composable
private fun TabQuadrantCell(
    slot: TabSlotState,
    isZoomed: Boolean,
    isHidden: Boolean,
    tabBridge: TabRuntimeBridge,
    onRun: () -> Unit,
    onStop: () -> Unit,
    onWipe: () -> Unit,
    onToggleZoom: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = when {
        slot.isRunning -> SolarOrange.copy(alpha = 0.85f)
        isZoomed -> NeonPurple
        else -> DeepSpaceCardBorder
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(DeepSpaceBg)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .testTag("tab_cell_t${slot.tabIndex + 1}"),
    ) {
        if (!isHidden) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DeepSpaceCard)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val dotColor = when {
                        slot.lastError != null -> NeonRed
                        slot.isRunning -> SolarOrange
                        slot.isWorkerReady -> NeonGreen
                        else -> TextMuted
                    }
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(
                        text = slot.label,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = slot.currentStep,
                        color = if (slot.isRunning) SolarOrange else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MiniTabActionChip(
                        label = if (slot.isRunning) {
                            stringResource(R.string.action_stop)
                        } else {
                            stringResource(R.string.action_run)
                        },
                        accent = if (slot.isRunning) NeonRed else NeonGreen,
                        onClick = if (slot.isRunning) onStop else onRun,
                        modifier = Modifier.testTag("tab_run_t${slot.tabIndex + 1}"),
                    )

                    MiniTabActionChip(
                        label = stringResource(R.string.action_wipe),
                        accent = SolarOrange,
                        onClick = onWipe,
                        modifier = Modifier.testTag("tab_wipe_t${slot.tabIndex + 1}"),
                    )

                    MiniTabActionChip(
                        label = if (isZoomed) {
                            stringResource(R.string.action_unzoom)
                        } else {
                            stringResource(R.string.action_zoom)
                        },
                        accent = if (isZoomed) ElectricBlue else NeonPurple,
                        onClick = onToggleZoom,
                        modifier = Modifier.testTag("tab_zoom_t${slot.tabIndex + 1}"),
                    )
                }
            }

            if (slot.isLoading) {
                LinearProgressIndicator(
                    progress = { (slot.pageProgress / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = NeonPurple,
                    trackColor = DeepSpaceBg,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(DeepSpaceBg),
        ) {
            AndroidView(
                factory = {
                    tabBridge.getPageContainer(slot.tabIndex).also { container ->
                        (container.parent as? ViewGroup)?.removeView(container)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            if (!isHidden && (slot.currentUrl.isBlank() || slot.currentUrl == "about:blank")) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(DeepSpaceBg.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = slot.label,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium.copy(
                                brush = Brush.horizontalGradient(
                                    listOf(NeonPurple, SolarOrange),
                                ),
                            ),
                        )
                        Text(
                            text = if (slot.isWorkerReady) "Ready to automate" else "Warming engine...",
                            color = TextMuted,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniTabActionChip(
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(accent.copy(alpha = 0.16f))
            .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = accent,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
        )
    }
}

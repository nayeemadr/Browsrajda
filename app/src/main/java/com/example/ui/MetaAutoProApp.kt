package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.engine.AutomationViewModel
import com.example.model.MainNavTab
import com.example.security.GateUiState
import com.example.ui.theme.DeepSpaceBg
import com.example.ui.theme.DeepSpaceCard
import com.example.ui.theme.DeepSpaceSurface
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun MetaAutoProApp(
    viewModel: AutomationViewModel = viewModel(),
) {
    val gateUiState by viewModel.gateUiState.collectAsStateWithLifecycle()
    val isGateRefreshing by viewModel.isGateRefreshing.collectAsStateWithLifecycle()
    val githubApproveState by viewModel.githubApproveState.collectAsStateWithLifecycle()

    when (val gate = gateUiState) {
        is GateUiState.ForceUpdate -> {
            ForceUpdateScreen(
                updateInfo = gate.updateInfo,
                isRefreshing = isGateRefreshing,
                onCheckAgain = { viewModel.verifyAccessAndUpdate(forceUiChecking = false) },
            )
        }
        is GateUiState.Checking, is GateUiState.Locked -> {
            LicenseLockScreen(
                gateState = gate,
                onRetryVerify = { viewModel.verifyAccessAndUpdate(forceUiChecking = true) },
                onOpenGitHubApprove = { viewModel.openGitHubApproveDialog(gate.hwid) },
            )
        }
        is GateUiState.Unlocked -> {
            UnlockedMetaAutoProContent(
                viewModel = viewModel,
                onOpenGitHubApprove = { viewModel.openGitHubApproveDialog() },
            )
        }
    }

    if (githubApproveState.isOpen) {
        GitHubKeyApproveDialog(
            state = githubApproveState,
            currentDeviceHwid = gateUiState.hwid,
            onKeyInputChange = { viewModel.updateGitHubKeyInput(it) },
            onTokenInputChange = { viewModel.updateGitHubTokenInput(it) },
            onRememberTokenChange = { viewModel.updateRememberGitHubToken(it) },
            onClearSavedToken = { viewModel.clearSavedGitHubToken() },
            onTargetChange = { viewModel.updateGitHubTarget(it) },
            onResetTarget = { viewModel.resetGitHubTarget() },
            onCheckStatus = { viewModel.checkKeyStatusOnGitHub() },
            onApproveKey = { viewModel.approveKeyOnGitHub() },
            onRevokeKey = { viewModel.revokeKeyOnGitHub() },
            onDismiss = { viewModel.closeGitHubApproveDialog() },
        )
    }
}

@Composable
private fun UnlockedMetaAutoProContent(
    viewModel: AutomationViewModel,
    onOpenGitHubApprove: () -> Unit,
) {
    val tabStates by viewModel.tabStates.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val vaultAccounts by viewModel.vaultAccounts.collectAsStateWithLifecycle()
    val password by viewModel.password.collectAsStateWithLifecycle()
    val country by viewModel.country.collectAsStateWithLifecycle()
    val extensions by viewModel.extensions.collectAsStateWithLifecycle()
    val activeNavTab by viewModel.activeNavTab.collectAsStateWithLifecycle()
    val zoomedTabIndex by viewModel.zoomedTabIndex.collectAsStateWithLifecycle()
    val controlsExpanded by viewModel.controlsExpanded.collectAsStateWithLifecycle()
    val selectedPopupExtension by viewModel.selectedPopupExtension.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.ensureSlotsInitialized()
    }

    LaunchedEffect(statusBanner) {
        statusBanner?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.dismissBanner()
        }
    }

    Scaffold(
        containerColor = DeepSpaceBg,
        contentWindowInsets = WindowInsets.navigationBars,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = DeepSpaceCard,
                    contentColor = TextPrimary,
                )
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = DeepSpaceSurface,
                contentColor = TextPrimary,
            ) {
                val navColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = NeonPurple,
                    selectedTextColor = TextPrimary,
                    indicatorColor = NeonPurple.copy(alpha = 0.2f),
                    unselectedIconColor = TextSecondary,
                    unselectedTextColor = TextSecondary,
                )

                NavigationBarItem(
                    selected = activeNavTab == MainNavTab.BROWSER,
                    onClick = { viewModel.selectNavTab(MainNavTab.BROWSER) },
                    icon = { Icon(Icons.Default.GridView, contentDescription = null) },
                    label = {
                        Text(
                            text = stringResource(R.string.nav_automation),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = navColors,
                    modifier = Modifier.testTag("nav_browser"),
                )

                NavigationBarItem(
                    selected = activeNavTab == MainNavTab.VAULT,
                    onClick = { viewModel.selectNavTab(MainNavTab.VAULT) },
                    icon = { Icon(Icons.Default.Storage, contentDescription = null) },
                    label = {
                        val vaultLabel = if (vaultAccounts.isEmpty()) {
                            stringResource(R.string.nav_vault)
                        } else {
                            "${stringResource(R.string.nav_vault)} (${vaultAccounts.size})"
                        }
                        Text(
                            text = vaultLabel,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = navColors,
                    modifier = Modifier.testTag("nav_vault"),
                )

                NavigationBarItem(
                    selected = activeNavTab == MainNavTab.EXTENSIONS,
                    onClick = { viewModel.selectNavTab(MainNavTab.EXTENSIONS) },
                    icon = { Icon(Icons.Default.Extension, contentDescription = null) },
                    label = {
                        val extLabel = if (extensions.isEmpty()) {
                            stringResource(R.string.nav_extensions)
                        } else {
                            "${stringResource(R.string.nav_extensions)} (${extensions.size})"
                        }
                        Text(
                            text = extLabel,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = navColors,
                    modifier = Modifier.testTag("nav_extensions"),
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(DeepSpaceBg)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(innerPadding),
        ) {
            val showControlsPanel = activeNavTab == MainNavTab.BROWSER && zoomedTabIndex == null
            TopControlHeader(
                password = password,
                country = country,
                tabStates = tabStates,
                controlsExpanded = controlsExpanded,
                showControlsPanel = showControlsPanel,
                onToggleControls = { viewModel.toggleControlsExpanded() },
                onPasswordChange = { viewModel.updatePassword(it) },
                onCountrySelected = { viewModel.selectCountry(it) },
                onStartAll = { viewModel.startAllTabs() },
                onStopAll = { viewModel.stopAllTabs() },
                onSelectTabSlot = { slot ->
                    viewModel.selectNavTab(MainNavTab.BROWSER)
                    viewModel.toggleZoom(slot)
                },
                onOpenGitHubApprove = onOpenGitHubApprove,
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                WebGridScreen(
                    tabStates = tabStates,
                    zoomedTabIndex = zoomedTabIndex,
                    isGridVisible = activeNavTab == MainNavTab.BROWSER,
                    tabBridge = viewModel.tabBridge,
                    onRunTab = { viewModel.startTab(it) },
                    onStopTab = { viewModel.stopTab(it) },
                    onWipeTab = { viewModel.wipeTab(it) },
                    onToggleZoom = { viewModel.toggleZoom(it) },
                    onExitZoom = { viewModel.exitZoom() },
                    modifier = Modifier.zIndex(if (activeNavTab == MainNavTab.BROWSER) 1f else -1f),
                )

                if (activeNavTab == MainNavTab.VAULT) {
                    VaultLogsScreen(
                        accounts = vaultAccounts,
                        logs = logs,
                        onExportXlsx = { viewModel.exportVaultXlsx() },
                        onShareXlsx = { viewModel.shareVaultXlsx() },
                        onClearVault = { viewModel.clearVault() },
                        onBackToBrowser = { viewModel.selectNavTab(MainNavTab.BROWSER) },
                        modifier = Modifier.zIndex(2f),
                    )
                }

                if (activeNavTab == MainNavTab.EXTENSIONS) {
                    ExtensionsScreen(
                        extensions = extensions,
                        selectedPopupExtension = selectedPopupExtension,
                        onInstallExtensionUri = { viewModel.installExtension(it) },
                        onToggleExtension = { viewModel.toggleExtension(it) },
                        onRemoveExtension = { viewModel.removeExtension(it) },
                        onOpenPopup = { viewModel.openExtensionPopup(it) },
                        onClosePopup = { viewModel.closeExtensionPopup() },
                        createPopupWebView = { viewModel.createPopupWebView(it) },
                        listExtensionFiles = { viewModel.listExtensionFiles(it) },
                        onBackToBrowser = { viewModel.selectNavTab(MainNavTab.BROWSER) },
                        modifier = Modifier.zIndex(2f),
                    )
                }
            }
        }
    }
}

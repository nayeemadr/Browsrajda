package com.example.engine

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.activation.ActivationGateGuard
import com.example.auth.DeviceAuthController
import com.example.license.LicenseManager
import com.example.model.CountryOption
import com.example.model.InstalledExtension
import com.example.model.LogLine
import com.example.model.MainNavTab
import com.example.model.TabSlotState
import com.example.model.VaultAccount
import com.example.scripts.AutomationScriptVault
import com.example.security.DeviceIdentityProvider
import com.example.security.GateUiState
import com.example.security.GitHubApproveDialogState
import com.example.security.GitHubKeyApprovalRepository
import com.example.security.GitHubRepoTarget
import com.example.security.KeyApprovalResult
import com.example.security.LicenseGateRepository
import com.example.security.RuntimeIntegrityGuard
import com.example.storage.VaultRepository
import java.lang.ref.WeakReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AutomationViewModel(application: Application) : AndroidViewModel(application) {
    val vaultRepo: VaultRepository = VaultRepository(application)
    val extensionManager: ExtensionManager = ExtensionManager(application)
    private val identityProvider: DeviceIdentityProvider = DeviceIdentityProvider(application)
    private var licenseRepo: LicenseGateRepository =
        LicenseGateRepository(identityProvider, RuntimeIntegrityGuard(application))
    private val githubApprovalRepo = GitHubKeyApprovalRepository(application)
    private val verifyMutex = Mutex()

    private val _gateUiState = MutableStateFlow<GateUiState>(
        GateUiState.Checking(identityProvider.getPermanentHwid())
    )
    val gateUiState: StateFlow<GateUiState> = _gateUiState.asStateFlow()

    private val _isGateRefreshing = MutableStateFlow(false)
    val isGateRefreshing: StateFlow<Boolean> = _isGateRefreshing.asStateFlow()

    private val _githubApproveState = MutableStateFlow(
        GitHubApproveDialogState(
            keyInput = identityProvider.getPermanentHwid(),
            tokenInput = githubApprovalRepo.loadSavedToken(),
            hasSavedToken = githubApprovalRepo.loadSavedToken().isNotEmpty(),
            target = githubApprovalRepo.loadSavedTarget(),
            defaultTarget = githubApprovalRepo.defaultTarget(),
        )
    )
    val githubApproveState: StateFlow<GitHubApproveDialogState> = _githubApproveState.asStateFlow()

    val tabBridge: TabRuntimeBridge = TabRuntimeBridge(
        context = application,
        vaultRepo = vaultRepo,
        extensionManager = extensionManager,
        isAccessUnlocked = { _gateUiState.value is GateUiState.Unlocked },
    )

    val tabStates: StateFlow<List<TabSlotState>> = tabBridge.tabStates
    val logs: StateFlow<List<LogLine>> = tabBridge.logs
    val vaultAccounts: StateFlow<List<VaultAccount>> = vaultRepo.accounts
    val password: StateFlow<String> = vaultRepo.password
    val country: StateFlow<CountryOption> = vaultRepo.country
    val extensions: StateFlow<List<InstalledExtension>> = extensionManager.extensions

    private val _activeNavTab = MutableStateFlow(MainNavTab.BROWSER)
    val activeNavTab: StateFlow<MainNavTab> = _activeNavTab.asStateFlow()

    private val _zoomedTabIndex = MutableStateFlow<Int?>(null)
    val zoomedTabIndex: StateFlow<Int?> = _zoomedTabIndex.asStateFlow()

    private val _controlsExpanded = MutableStateFlow(true)
    val controlsExpanded: StateFlow<Boolean> = _controlsExpanded.asStateFlow()

    private val _selectedPopupExtension = MutableStateFlow<InstalledExtension?>(null)
    val selectedPopupExtension: StateFlow<InstalledExtension?> = _selectedPopupExtension.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private var slotsInitialized: Boolean = false
    private var activePopupRef: WeakReference<Pair<String, WebView>>? = null

    @Volatile
    private var lastVerifyCheckAtMs: Long = 0L

    init {
        LicenseManager.warmUpSessionState(application)
        DeviceAuthController.initializeSession(application)
        ActivationGateGuard.verifyAppSignature(application)
        AutomationScriptVault.preloadManifestMetadata()
        verifyAccessAndUpdate(true)
        viewModelScope.launch {
            while (isActive) {
                delay(90_000L)
                if (_gateUiState.value is GateUiState.Unlocked) {
                    verifyAccessAndUpdate(false)
                }
            }
        }
    }

    internal fun installLicenseRepositoryForTest(repo: LicenseGateRepository) {
        licenseRepo = repo
        verifyAccessAndUpdate(true)
    }

    fun onAppResumed() {
        val unlockedOrForceUpdate = _gateUiState.value is GateUiState.Unlocked ||
            _gateUiState.value is GateUiState.ForceUpdate
        verifyAccessAndUpdate(!unlockedOrForceUpdate)
    }

    fun verifyAccessAndUpdate(forceUiChecking: Boolean = true) {
        viewModelScope.launch {
            verifyMutex.withLock {
                val currentGate = _gateUiState.value
                if (forceUiChecking && currentGate !is GateUiState.ForceUpdate) {
                    _gateUiState.value = GateUiState.Checking(licenseRepo.currentDeviceHwid())
                }
                _isGateRefreshing.value = true
                try {
                    val result = licenseRepo.verifyLiveAccess()
                    lastVerifyCheckAtMs = System.currentTimeMillis()
                    if (result !is GateUiState.Unlocked) {
                        stopAllTabsInternal()
                    }
                    _gateUiState.value = result
                } finally {
                    _isGateRefreshing.value = false
                }
            }
        }
    }

    private fun guardActionPermitted(): Boolean {
        val gate = _gateUiState.value
        if (gate !is GateUiState.Unlocked) return false
        val now = System.currentTimeMillis()
        if (now - lastVerifyCheckAtMs > 15_000L && !verifyMutex.isLocked) {
            verifyAccessAndUpdate(false)
        }
        return _gateUiState.value is GateUiState.Unlocked
    }

    fun ensureSlotsInitialized() {
        if (guardActionPermitted() && !slotsInitialized) {
            slotsInitialized = true
            tabBridge.initializeAllSlots()
        }
    }

    fun selectNavTab(tab: MainNavTab) {
        if (guardActionPermitted()) {
            _activeNavTab.value = tab
        }
    }

    fun toggleControlsExpanded() {
        if (guardActionPermitted()) {
            _controlsExpanded.value = !_controlsExpanded.value
        }
    }

    fun updatePassword(newPassword: String) {
        if (guardActionPermitted()) {
            vaultRepo.setPassword(newPassword)
        }
    }

    fun selectCountry(option: CountryOption) {
        if (guardActionPermitted()) {
            tabBridge.setCountryOnWorkers(option)
        }
    }

    fun startTab(slotIndex: Int) {
        if (!guardActionPermitted()) return
        val pw = password.value.trim()
        if (pw.length < 6) {
            _statusBanner.value = "Enter an Account Password (at least 6 characters)"
        } else {
            ensureSlotsInitialized()
            tabBridge.startTab(slotIndex, pw, country.value)
        }
    }

    fun stopTab(slotIndex: Int) {
        tabBridge.stopTab(slotIndex)
    }

    fun startAllTabs() {
        if (!guardActionPermitted()) return
        val pw = password.value.trim()
        if (pw.length < 6) {
            _statusBanner.value = "Enter an Account Password (at least 6 characters)"
            return
        }
        ensureSlotsInitialized()
        val currentCountry = country.value
        for (slot in 0 until 4) {
            tabBridge.startTab(slot, pw, currentCountry)
        }
    }

    fun stopAllTabs() {
        stopAllTabsInternal()
    }

    private fun stopAllTabsInternal() {
        for (slot in 0 until 4) {
            tabBridge.stopTab(slot)
        }
    }

    fun wipeTab(slotIndex: Int) {
        if (guardActionPermitted()) {
            ensureSlotsInitialized()
            tabBridge.wipeTab(slotIndex)
        }
    }

    fun refreshTab(slotIndex: Int) {
        if (guardActionPermitted()) {
            tabBridge.refreshTab(slotIndex)
        }
    }

    fun toggleZoom(slotIndex: Int) {
        if (!guardActionPermitted()) return
        val next = if (_zoomedTabIndex.value == slotIndex) null else slotIndex
        _zoomedTabIndex.value = next
        if (next != null) {
            tabBridge.setActiveSlot(next)
        }
    }

    fun exitZoom() {
        _zoomedTabIndex.value = null
    }

    fun installExtension(uri: Uri) {
        if (!guardActionPermitted()) return
        viewModelScope.launch {
            val res = extensionManager.installFromUri(uri)
            res.fold(
                onSuccess = { ext ->
                    _statusBanner.value = "Installed ${ext.name} v${ext.version}"
                },
                onFailure = { err ->
                    _statusBanner.value = err.message ?: "Failed to install extension archive"
                },
            )
        }
    }

    fun toggleExtension(id: String) {
        if (!guardActionPermitted()) return
        val current = extensions.value.firstOrNull { it.id == id } ?: return
        extensionManager.toggleExtension(id, !current.enabled)
    }

    fun toggleExtension(id: String, enabled: Boolean) {
        if (guardActionPermitted()) {
            extensionManager.toggleExtension(id, enabled)
        }
    }

    fun removeExtension(id: String) {
        if (!guardActionPermitted()) return
        if (_selectedPopupExtension.value?.id == id) {
            _selectedPopupExtension.value = null
        }
        extensionManager.removeExtension(id)
    }

    fun openExtensionPopup(ext: InstalledExtension) {
        if (guardActionPermitted()) {
            _selectedPopupExtension.value = ext
        }
    }

    fun closeExtensionPopup() {
        activePopupRef = null
        extensionManager.registerActivePopup(null, null)
        _selectedPopupExtension.value = null
    }

    fun createPopupWebView(ext: InstalledExtension): WebView {
        val ctx = getApplication<Application>()
        val popupPath = ext.popupPath ?: ext.optionsPath ?: "popup.html"
        val popupRel = popupPath.trimStart('/').removePrefix("./")
        val popupUrl = "https://${ExtensionManager.VIRTUAL_ASSET_HOST}/${ext.id}/$popupRel"
        val initScript = extensionManager.buildPopupInitScript(ext.id)

        val webView = WebView(ctx).apply {
            setBackgroundColor(-15656921)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching {
                val profile = ProfileStore.getInstance().getOrCreateProfile("meta_workers")
                WebViewCompat.setProfile(webView, profile.name)
            }
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            userAgentString = (userAgentString ?: "")
                .replace("; wv)", ")")
                .replace(" wv", "")
        }
        webView.addJavascriptInterface(ExtensionJsBridge(-1, extensionManager), "__AT_EXT_BRIDGE__")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(webView, initScript, setOf("*"))
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    extensionManager.emitLog(0, "ERROR", "[Popup:${ext.name}] ${consoleMessage.message()}")
                }
                return super.onConsoleMessage(consoleMessage)
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return extensionManager.interceptRequest(request)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript(initScript, null)
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                closeExtensionPopup()
                runCatching { view.destroy() }
                return true
            }
        }
        activePopupRef = WeakReference(ext.id to webView)
        extensionManager.registerActivePopup(ext.id, webView)
        webView.loadUrl(popupUrl)
        return webView
    }

    fun listExtensionFiles(ext: InstalledExtension): List<Pair<String, Long>> {
        return extensionManager.listExtensionFiles(ext)
    }

    fun exportVaultXlsx() {
        if (!guardActionPermitted()) return
        viewModelScope.launch {
            vaultRepo.exportXlsxNow().fold(
                onSuccess = { path -> _statusBanner.value = "Saved Excel file to $path" },
                onFailure = { err -> _statusBanner.value = err.message ?: "Export failed" },
            )
        }
    }

    fun shareVaultXlsx() {
        if (!guardActionPermitted()) return
        viewModelScope.launch {
            vaultRepo.getShareableXlsxUri().fold(
                onSuccess = { uri ->
                    val app = getApplication<Application>()
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val chooser = Intent.createChooser(intent, "Share meta_vault.xlsx").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    app.startActivity(chooser)
                },
                onFailure = { err -> _statusBanner.value = err.message ?: "Share failed" },
            )
        }
    }

    fun clearVault() {
        if (guardActionPermitted()) {
            vaultRepo.clearVault()
            _statusBanner.value = "Vault cleared"
        }
    }

    fun dismissBanner() {
        _statusBanner.value = null
    }

    fun openGitHubApproveDialog(prefillKey: String = licenseRepo.currentDeviceHwid()) {
        val savedToken = githubApprovalRepo.loadSavedToken()
        val savedTarget = githubApprovalRepo.loadSavedTarget()
        val defTarget = githubApprovalRepo.defaultTarget()
        _githubApproveState.value = _githubApproveState.value.copy(
            isOpen = true,
            keyInput = prefillKey.ifBlank { licenseRepo.currentDeviceHwid() },
            tokenInput = _githubApproveState.value.tokenInput.ifBlank { savedToken },
            hasSavedToken = savedToken.isNotEmpty(),
            target = savedTarget,
            defaultTarget = defTarget,
            statusMessage = null,
            isStatusError = false,
            lastCommitUrl = null,
        )
    }

    fun closeGitHubApproveDialog() {
        _githubApproveState.value = _githubApproveState.value.copy(
            isOpen = false,
            isSubmitting = false,
            isCheckingStatus = false,
        )
    }

    fun updateGitHubKeyInput(value: String) {
        _githubApproveState.value = _githubApproveState.value.copy(
            keyInput = value,
            checkedKeyPresent = null,
            statusMessage = null,
            isStatusError = false,
        )
    }

    fun updateGitHubTokenInput(value: String) {
        _githubApproveState.value = _githubApproveState.value.copy(
            tokenInput = value,
            statusMessage = null,
            isStatusError = false,
        )
    }

    fun updateRememberGitHubToken(remember: Boolean) {
        _githubApproveState.value = _githubApproveState.value.copy(rememberToken = remember)
        if (!remember) {
            githubApprovalRepo.clearSavedToken()
            _githubApproveState.value = _githubApproveState.value.copy(hasSavedToken = false)
        }
    }

    fun clearSavedGitHubToken() {
        githubApprovalRepo.clearSavedToken()
        _githubApproveState.value = _githubApproveState.value.copy(
            tokenInput = "",
            hasSavedToken = false,
            statusMessage = "Saved GitHub token cleared.",
            isStatusError = false,
        )
    }

    fun updateGitHubTarget(target: GitHubRepoTarget) {
        _githubApproveState.value = _githubApproveState.value.copy(
            target = target,
            checkedKeyPresent = null,
            statusMessage = null,
            isStatusError = false,
        )
    }

    fun resetGitHubTarget() {
        val reset = githubApprovalRepo.resetTarget()
        _githubApproveState.value = _githubApproveState.value.copy(
            target = reset,
            checkedKeyPresent = null,
            statusMessage = "Target reset to ${reset.slug}/${reset.filePath}.",
            isStatusError = false,
        )
    }

    fun checkKeyStatusOnGitHub() {
        val state = _githubApproveState.value
        if (state.isSubmitting || state.isCheckingStatus) return
        viewModelScope.launch {
            _githubApproveState.value = state.copy(
                isCheckingStatus = true,
                statusMessage = null,
                isStatusError = false,
            )
            when (val res = githubApprovalRepo.checkKeyStatus(state.target, state.keyInput, state.tokenInput)) {
                is KeyApprovalResult.CheckStatus -> {
                    _githubApproveState.value = _githubApproveState.value.copy(
                        isCheckingStatus = false,
                        checkedKeyPresent = res.isApproved,
                        remoteKeyCount = res.totalKeys,
                        statusMessage = res.message,
                        isStatusError = false,
                    )
                }
                is KeyApprovalResult.Error -> {
                    _githubApproveState.value = _githubApproveState.value.copy(
                        isCheckingStatus = false,
                        statusMessage = res.message,
                        isStatusError = true,
                    )
                }
                else -> {
                    _githubApproveState.value = _githubApproveState.value.copy(isCheckingStatus = false)
                }
            }
        }
    }

    fun approveKeyOnGitHub() {
        val state = _githubApproveState.value
        if (state.isSubmitting || state.isCheckingStatus) return
        viewModelScope.launch {
            _githubApproveState.value = state.copy(
                isSubmitting = true,
                statusMessage = null,
                isStatusError = false,
                lastCommitUrl = null,
            )
            githubApprovalRepo.saveTarget(state.target)
            if (state.rememberToken && state.tokenInput.isNotBlank()) {
                githubApprovalRepo.saveToken(state.tokenInput)
            }
            val result = githubApprovalRepo.approveKeyOnGitHub(
                target = state.target,
                rawKey = state.keyInput,
                rawToken = state.tokenInput,
            )
            when (result) {
                is KeyApprovalResult.Approved -> {
                    _githubApproveState.value = _githubApproveState.value.copy(
                        isSubmitting = false,
                        hasSavedToken = state.rememberToken && state.tokenInput.isNotBlank(),
                        checkedKeyPresent = true,
                        remoteKeyCount = result.totalKeys,
                        statusMessage = result.message,
                        isStatusError = false,
                        lastCommitUrl = result.commitUrl,
                    )
                    _statusBanner.value = "Approved ${result.key} on GitHub"
                    if (result.key == licenseRepo.currentDeviceHwid()) {
                        verifyAccessAndUpdate(forceUiChecking = false)
                    }
                }
                is KeyApprovalResult.AlreadyApproved -> {
                    _githubApproveState.value = _githubApproveState.value.copy(
                        isSubmitting = false,
                        hasSavedToken = state.rememberToken && state.tokenInput.isNotBlank(),
                        checkedKeyPresent = true,
                        remoteKeyCount = result.totalKeys,
                        statusMessage = result.message,
                        isStatusError = false,
                    )
                    if (result.key == licenseRepo.currentDeviceHwid()) {
                        verifyAccessAndUpdate(forceUiChecking = false)
                    }
                }
                is KeyApprovalResult.Error -> {
                    _githubApproveState.value = _githubApproveState.value.copy(
                        isSubmitting = false,
                        statusMessage = result.message,
                        isStatusError = true,
                    )
                }
                else -> {
                    _githubApproveState.value = _githubApproveState.value.copy(isSubmitting = false)
                }
            }
        }
    }

    fun revokeKeyOnGitHub() {
        val state = _githubApproveState.value
        if (state.isSubmitting || state.isCheckingStatus) return
        viewModelScope.launch {
            _githubApproveState.value = state.copy(
                isSubmitting = true,
                statusMessage = null,
                isStatusError = false,
                lastCommitUrl = null,
            )
            githubApprovalRepo.saveTarget(state.target)
            if (state.rememberToken && state.tokenInput.isNotBlank()) {
                githubApprovalRepo.saveToken(state.tokenInput)
            }
            when (val res = githubApprovalRepo.revokeKeyOnGitHub(state.target, state.keyInput, state.tokenInput)) {
                is KeyApprovalResult.Revoked -> {
                    _githubApproveState.value = _githubApproveState.value.copy(
                        isSubmitting = false,
                        checkedKeyPresent = false,
                        remoteKeyCount = res.totalKeys,
                        statusMessage = res.message,
                        isStatusError = false,
                        lastCommitUrl = res.commitUrl,
                    )
                    _statusBanner.value = "Revoked ${res.key} from GitHub"
                }
                is KeyApprovalResult.CheckStatus -> {
                    _githubApproveState.value = _githubApproveState.value.copy(
                        isSubmitting = false,
                        checkedKeyPresent = res.isApproved,
                        remoteKeyCount = res.totalKeys,
                        statusMessage = res.message,
                        isStatusError = false,
                    )
                }
                is KeyApprovalResult.Error -> {
                    _githubApproveState.value = _githubApproveState.value.copy(
                        isSubmitting = false,
                        statusMessage = res.message,
                        isStatusError = true,
                    )
                }
                else -> {
                    _githubApproveState.value = _githubApproveState.value.copy(isSubmitting = false)
                }
            }
        }
    }

    fun onTrimMemory(level: Int) {
        if (level >= 40) {
            activePopupRef?.get()?.second?.let { webView ->
                runCatching { webView.clearCache(false) }
            }
        }
        tabBridge.trimMemory(level)
        extensionManager.trimMemory(level)
    }

    override fun onCleared() {
        super.onCleared()
        tabBridge.destroyAll()
        extensionManager.destroyAll()
    }
}

package com.example.engine

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.model.ContentScriptRule
import com.example.model.DnrQueryRedirectRule
import com.example.model.InstalledExtension
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream

class ExtensionManager(private val context: Context) {

    companion object {
        const val DEFAULT_CHUNK_SIZE = 262144
        const val INLINE_SCRIPT_MAX_BYTES = 24576
        const val VIRTUAL_ASSET_HOST = "ext-assets.local"
        const val VIRTUAL_ASSET_ORIGIN = "https://ext-assets.local"

        fun findZipOffset(bytes: ByteArray): Int {
            require(bytes.size >= 4) { "File too small to be a valid .zip or .crx extension" }
            if (isPkZipHeader(bytes, 0)) return 0

            // "Cr24" header for Chrome .crx2 / .crx3
            if (bytes[0] == 67.toByte() &&
                bytes[1] == 114.toByte() &&
                bytes[2] == 50.toByte() &&
                bytes[3] == 52.toByte() &&
                bytes.size >= 16
            ) {
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                when (bb.getInt(4)) {
                    2 -> {
                        val pubKeyLen = bb.getInt(8)
                        val sigLen = bb.getInt(12)
                        val offset = 16 + pubKeyLen + sigLen
                        if (offset in 16 until (bytes.size - 4) && isPkZipHeader(bytes, offset)) {
                            return offset
                        }
                    }
                    3 -> {
                        val headerSize = bb.getInt(8)
                        val offset = 12 + headerSize
                        if (offset in 12 until (bytes.size - 4) && isPkZipHeader(bytes, offset)) {
                            return offset
                        }
                    }
                }
            }

            val limit = minOf(bytes.size - 4, DEFAULT_CHUNK_SIZE)
            for (i in 0..limit) {
                if (isPkZipHeader(bytes, i)) {
                    return i
                }
            }
            error("Unsupported file format: expected .zip or .crx extension")
        }

        private fun isPkZipHeader(bytes: ByteArray, index: Int): Boolean {
            return index >= 0 &&
                index + 3 < bytes.size &&
                bytes[index] == 80.toByte() &&
                bytes[index + 1] == 75.toByte() &&
                bytes[index + 2] == 3.toByte() &&
                bytes[index + 3] == 4.toByte()
        }

        fun matchGlobPattern(pattern: String, url: String): Boolean {
            val p = pattern.trim()
            if (p == "<all_urls>" || p == "*") return true
            val parsed = parseMatchPattern(p) ?: return false
            return parsed.matches(url)
        }

        private fun parseMatchPattern(pattern: String): Regex? {
            val schemeSep = pattern.indexOf("://")
            if (schemeSep <= 0) return null
            val scheme = pattern.substring(0, schemeSep)
            val rest = pattern.substring(schemeSep + 3)
            val slashIdx = rest.indexOf('/')
            val host = if (slashIdx >= 0) rest.substring(0, slashIdx) else rest
            val path = if (slashIdx >= 0) rest.substring(slashIdx) else "/*"

            val schemeRegex = when (scheme) {
                "*" -> "https?"
                "http" -> "http"
                "https" -> "https"
                else -> Regex.escape(scheme)
            }
            val hostRegex = when {
                host == "*" -> "[^/]+"
                host.startsWith("*.") -> "(?:[^/]+\\.)?${Regex.escape(host.removePrefix("*."))}"
                else -> Regex.escape(host)
            }
            val pathRegex = buildString {
                for (c in path) {
                    if (c == '*') append(".*") else append(Regex.escape(c.toString()))
                }
            }
            return Regex("^$schemeRegex://$hostRegex$pathRegex$", RegexOption.IGNORE_CASE)
        }
    }

    private data class PendingBgMessage(
        val slotIndex: Int,
        val reqId: String,
        val msgJson: String,
        val frameId: Int = 0,
        val frameUrl: String = ""
    )

    private data class PendingDispatch(
        val extId: String,
        val slotIndex: Int,
        val remaining: AtomicInteger,
        val resolved: AtomicBoolean = AtomicBoolean(false)
    )

    private data class TabFrameInfo(
        val frameId: Int,
        val url: String,
        val parentFrameId: Int
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val baseDir = File(context.filesDir, "extensions").apply { mkdirs() }
    private val registryFile = File(baseDir, "registry.json")

    private val storageLocks = ConcurrentHashMap<String, Any>()
    private val storageCaches = ConcurrentHashMap<String, ConcurrentHashMap<String, Any>>()
    private val runtimeKvGlobal = ConcurrentHashMap<String, ConcurrentHashMap<String, Any>>()
    private val runtimeKvTabScoped = ConcurrentHashMap<String, ConcurrentHashMap<String, Any>>()

    private val bgContainer = FrameLayout(context)
    private val bgWebViews = ConcurrentHashMap<String, WebView>()
    private val bgReadyFlags = ConcurrentHashMap<String, Boolean>()
    private val offscreenWebViews = ConcurrentHashMap<String, WebView>()
    private val offscreenReadyFlags = ConcurrentHashMap<String, Boolean>()
    private val pendingBgMessages = ConcurrentHashMap<String, ConcurrentLinkedQueue<PendingBgMessage>>()
    private val pendingOffscreenMessages = ConcurrentHashMap<String, ConcurrentLinkedQueue<PendingBgMessage>>()
    private val pendingDispatches = ConcurrentHashMap<String, PendingDispatch>()
    private val resolvedRuntimeReplies = ConcurrentHashMap<String, String>()
    private val resolvedFetchReplies = ConcurrentHashMap<String, String>()
    private val bgCrashTimestamps = ConcurrentHashMap<String, Long>()
    private val bgCrashCounts = ConcurrentHashMap<String, Int>()
    private val tabFrames = ConcurrentHashMap<Int, ConcurrentHashMap<Int, TabFrameInfo>>()
    private val dynamicContentScripts = ConcurrentHashMap<String, MutableList<ContentScriptRule>>()
    private val dynamicDnrRules = ConcurrentHashMap<String, MutableList<Pair<Int, DnrQueryRedirectRule>>>()
    private val sessionDnrRules = ConcurrentHashMap<String, MutableList<Pair<Int, DnrQueryRedirectRule>>>()

    private var activePopupRef: WeakReference<Pair<String, WebView>>? = null

    private val _extensions = MutableStateFlow<List<InstalledExtension>>(emptyList())
    val extensions: StateFlow<List<InstalledExtension>> = _extensions.asStateFlow()

    private val revisionCounter = AtomicLong(1L)
    private val _revision = MutableStateFlow(1L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile
    private var cachedDocStartRevision = -1L

    @Volatile
    private var cachedDocStartScript = ""

    var onExtensionLog: ((Int, String, String) -> Unit)? = null
    var onStorageChanged: ((String, String) -> Unit)? = null
    var onTabUrlsProvider: (() -> List<String>)? = null
    var onActiveTabIndexProvider: (() -> Int)? = null
    var onCaptureTabProvider: ((Int, String, Int, (String?) -> Unit) -> Unit)? = null
    var onResolveTabRuntimeMessage: ((Int, String, String, String) -> Unit)? = null
    var onDispatchToTab: ((Int, String, String, Int, String) -> Unit)? = null
    var onExecuteScriptInTab: ((Int, String, Boolean, Int, String) -> Unit)? = null
    var onEvaluateInMainFrame: ((Int, String) -> Unit)? = null

    val backgroundContainer: FrameLayout
        get() = bgContainer

    init {
        loadRegistry()
    }

    fun registerActivePopup(extId: String?, webView: WebView?) {
        activePopupRef = if (extId == null || webView == null) {
            null
        } else {
            WeakReference(extId to webView)
        }
    }

    fun emitLog(slotIndex: Int, level: String, message: String) {
        val safeSlot = if (slotIndex in 0 until 4) slotIndex else 0
        onExtensionLog?.invoke(safeSlot, level, message)
    }

    private fun bumpRevision() {
        cachedDocStartRevision = -1L
        val next = revisionCounter.incrementAndGet()
        _revision.value = next
    }

    private fun getStorageLock(extId: String): Any {
        return storageLocks.getOrPut(extId) { Any() }
    }

    private fun storageFileFor(extId: String): File {
        return File(File(baseDir, extId), "storage_local.json")
    }

    private fun loadRegistry() {
        if (!registryFile.exists()) return
        runCatching {
            val arr = JSONArray(registryFile.readText(Charsets.UTF_8))
            val list = mutableListOf<InstalledExtension>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val dirPath = obj.optString("directoryPath")
                if (dirPath.isBlank()) continue
                val dir = File(dirPath)
                if (!dir.exists()) continue

                val manifestFile = findManifestFile(dir)
                val rawManifest = obj.optString("manifestJson").takeIf { it.isNotBlank() }
                    ?: manifestFile?.takeIf { it.exists() }?.readText(Charsets.UTF_8)
                    ?: "{}"

                val dnrRules = if (obj.has("dnrRedirectRules")) {
                    parseDnrRules(obj.optJSONArray("dnrRedirectRules"))
                } else {
                    runCatching { parseDnrRulesFromManifest(dir, JSONObject(rawManifest)) }
                        .getOrElse { emptyList() }
                }

                val stats by lazy { computeDirStats(dir) }
                list.add(
                    InstalledExtension(
                        id = obj.optString("id"),
                        name = obj.optString("name", "Extension"),
                        version = obj.optString("version", "1.0"),
                        description = obj.optString("description", ""),
                        enabled = obj.optBoolean("enabled", true),
                        directoryPath = dirPath,
                        popupPath = obj.optString("popupPath").takeIf { it.isNotBlank() },
                        backgroundScripts = jsonToList(obj.optJSONArray("backgroundScripts")),
                        contentScripts = parseRules(obj.optJSONArray("contentScripts")),
                        iconPath = obj.optString("iconPath").takeIf { it.isNotBlank() },
                        optionsPath = obj.optString("optionsPath").takeIf { it.isNotBlank() },
                        fileCount = obj.optInt("fileCount", stats.first),
                        totalSizeBytes = obj.optLong("totalSizeBytes", stats.second),
                        backgroundModule = obj.optBoolean("backgroundModule", false),
                        backgroundPage = obj.optString("backgroundPage").takeIf { it.isNotBlank() },
                        dnrRedirectRules = dnrRules,
                        manifestJson = rawManifest
                    )
                )
            }
            _extensions.value = list
            bumpRevision()
        }
    }

    @Synchronized
    private fun saveRegistry(list: List<InstalledExtension>) {
        val arr = JSONArray()
        for (ext in list) {
            val obj = JSONObject().apply {
                put("id", ext.id)
                put("name", ext.name)
                put("version", ext.version)
                put("description", ext.description)
                put("enabled", ext.enabled)
                put("directoryPath", ext.directoryPath)
                put("popupPath", ext.popupPath ?: "")
                put("iconPath", ext.iconPath ?: "")
                put("optionsPath", ext.optionsPath ?: "")
                put("fileCount", ext.fileCount)
                put("totalSizeBytes", ext.totalSizeBytes)
                put("backgroundModule", ext.backgroundModule)
                put("backgroundPage", ext.backgroundPage ?: "")
                put("backgroundScripts", JSONArray(ext.backgroundScripts))
                put("manifestJson", ext.manifestJson)

                val csArr = JSONArray()
                for (cs in ext.contentScripts) {
                    csArr.put(
                        JSONObject().apply {
                            put("matches", JSONArray(cs.matches))
                            put("excludeMatches", JSONArray(cs.excludeMatches))
                            put("jsFiles", JSONArray(cs.jsFiles))
                            put("cssFiles", JSONArray(cs.cssFiles))
                            put("runAt", cs.runAt)
                            put("allFrames", cs.allFrames)
                            put("matchAboutBlank", cs.matchAboutBlank)
                            put("includeGlobs", JSONArray(cs.includeGlobs))
                            put("excludeGlobs", JSONArray(cs.excludeGlobs))
                        }
                    )
                }
                put("contentScripts", csArr)

                val dnrArr = JSONArray()
                for (rule in ext.dnrRedirectRules) {
                    dnrArr.put(
                        JSONObject().apply {
                            put("regexFilter", rule.regexFilter)
                            put("resourceTypes", JSONArray(rule.resourceTypes))
                            put("queryParams", JSONObject(rule.queryParams))
                        }
                    )
                }
                put("dnrRedirectRules", dnrArr)
            }
            arr.put(obj)
        }
        registryFile.writeText(arr.toString(), Charsets.UTF_8)
    }

    suspend fun installFromUri(uri: Uri): Result<InstalledExtension> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to read selected extension file")
            installFromBytes(bytes).getOrThrow()
        }
    }

    fun installFromBytes(rawBytes: ByteArray): Result<InstalledExtension> = runCatching {
        val zipOffset = findZipOffset(rawBytes)
        val staging = File(baseDir, "_staging_${UUID.randomUUID().toString().take(8)}")
        staging.mkdirs()
        try {
            unzipSafely(rawBytes, zipOffset, staging)
            val manifestFile = findManifestFile(staging)
                ?: error("manifest.json not found in archive")
            val contentRoot = manifestFile.parentFile ?: staging
            val manifestText = manifestFile.readText(Charsets.UTF_8)
            val manifest = JSONObject(manifestText)

            val name = manifest.optString("name", "Custom Extension").ifBlank { "Custom Extension" }
            val version = manifest.optString("version", "1.0.0").ifBlank { "1.0.0" }
            val description = manifest.optString("description", "")
            val extId = deriveExtensionId(manifest, name)

            stopBackgroundRunner(extId)
            val targetDir = File(baseDir, extId)
            val existingStorage = File(targetDir, "storage_local.json")
            val preservedStorage = if (existingStorage.exists() && existingStorage.isFile) {
                runCatching { existingStorage.readBytes() }.getOrNull()
            } else {
                null
            }

            if (targetDir.exists()) {
                targetDir.deleteRecursively()
            }
            targetDir.mkdirs()
            copyDirectoryContents(contentRoot, targetDir)

            if (preservedStorage != null) {
                File(targetDir, "storage_local.json").writeBytes(preservedStorage)
            }
            storageCaches.remove(extId)

            val actionPopup = manifest.optJSONObject("action")?.optString("default_popup")?.takeIf { it.isNotBlank() }
                ?: manifest.optJSONObject("browser_action")?.optString("default_popup")?.takeIf { it.isNotBlank() }
                ?: manifest.optJSONObject("page_action")?.optString("default_popup")?.takeIf { it.isNotBlank() }

            val optionsPath = manifest.optJSONObject("options_ui")?.optString("page")?.takeIf { it.isNotBlank() }
                ?: manifest.optString("options_page").takeIf { it.isNotBlank() }

            val iconsObj = manifest.optJSONObject("icons")
            val iconPath = if (iconsObj != null) {
                iconsObj.keys().asSequence().mapNotNull { key ->
                    val path = iconsObj.optString(key)
                    if (path.isNullOrBlank()) null else (key.toIntOrNull() ?: 0) to path
                }.maxByOrNull { it.first }?.second
            } else {
                null
            }

            val bgScripts = mutableListOf<String>()
            var bgModule = false
            var bgPage: String? = null
            var bgDefaults: JSONObject? = null
            val bgObj = manifest.optJSONObject("background")
            if (bgObj != null) {
                val sw = bgObj.optString("service_worker")
                if (!sw.isNullOrBlank()) {
                    bgScripts.add(cleanRelativePath(sw))
                }
                bgModule = bgObj.optString("type").equals("module", ignoreCase = true)
                bgPage = bgObj.optString("page").takeIf { it.isNotBlank() }?.let { cleanRelativePath(it) }
                bgDefaults = bgObj.optJSONObject("defaults")
                val scriptsArr = bgObj.optJSONArray("scripts")
                if (scriptsArr != null) {
                    for (i in 0 until scriptsArr.length()) {
                        val s = scriptsArr.optString(i)
                        if (!s.isNullOrBlank()) {
                            bgScripts.add(cleanRelativePath(s))
                        }
                    }
                }
            } else {
                bgPage = manifest.optString("background_page").takeIf { it.isNotBlank() }?.let { cleanRelativePath(it) }
            }

            val contentScripts = mutableListOf<ContentScriptRule>()
            val csArr = manifest.optJSONArray("content_scripts")
            if (csArr != null) {
                for (i in 0 until csArr.length()) {
                    val csObj = csArr.optJSONObject(i) ?: continue
                    val matches = jsonToList(csObj.optJSONArray("matches"))
                    val excludeMatches = jsonToList(csObj.optJSONArray("exclude_matches"))
                    val jsFiles = jsonToList(csObj.optJSONArray("js")).map { cleanRelativePath(it) }
                    val cssFiles = jsonToList(csObj.optJSONArray("css")).map { cleanRelativePath(it) }
                    val runAt = csObj.optString("run_at", "document_idle")
                    val allFrames = csObj.optBoolean("all_frames", false)
                    val matchAboutBlank = csObj.optBoolean("match_about_blank", false) ||
                        csObj.optBoolean("match_origin_as_fallback", false)
                    val includeGlobs = jsonToList(csObj.optJSONArray("include_globs"))
                    val excludeGlobs = jsonToList(csObj.optJSONArray("exclude_globs"))
                    contentScripts.add(
                        ContentScriptRule(
                            matches = matches,
                            excludeMatches = excludeMatches,
                            jsFiles = jsFiles,
                            cssFiles = cssFiles,
                            runAt = runAt,
                            allFrames = allFrames,
                            matchAboutBlank = matchAboutBlank,
                            includeGlobs = includeGlobs,
                            excludeGlobs = excludeGlobs
                        )
                    )
                }
            }

            val dnrRules = parseDnrRulesFromManifest(targetDir, manifest)
            val (fileCount, totalSizeBytes) = computeDirStats(targetDir)
            val existing = _extensions.value.firstOrNull { it.id == extId }
            val enabled = existing?.enabled ?: true
            val effectivePopup = actionPopup ?: optionsPath

            val installed = InstalledExtension(
                id = extId,
                name = name,
                version = version,
                description = description,
                enabled = enabled,
                directoryPath = targetDir.absolutePath,
                popupPath = effectivePopup?.let { cleanRelativePath(it) },
                backgroundScripts = bgScripts,
                contentScripts = contentScripts,
                iconPath = iconPath?.let { cleanRelativePath(it) },
                optionsPath = optionsPath?.let { cleanRelativePath(it) },
                fileCount = fileCount,
                totalSizeBytes = totalSizeBytes,
                backgroundModule = bgModule,
                backgroundPage = bgPage,
                dnrRedirectRules = dnrRules,
                manifestJson = manifestText
            )

            val updatedList = _extensions.value.filterNot { it.id == extId } + installed
            _extensions.value = updatedList
            saveRegistry(updatedList)

            val seededFromDefaults = seedInitialStorageIfEmpty(installed, bgDefaults)
            mainHandler.post {
                runCatching {
                    syncBackgroundRunners(if (seededFromDefaults) null else extId)
                }
            }
            bumpRevision()
            installed
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun seedInitialStorageIfEmpty(ext: InstalledExtension, bgDefaults: JSONObject?): Boolean {
        val existing = loadStorageMap(ext.id)
        if (!existing.isEmpty() || bgDefaults == null || bgDefaults.length() <= 0) {
            return false
        }
        storageSet(ext.id, bgDefaults.toString())
        emitLog(0, "INFO", "[Ext:${ext.name}] Seeded initial storage from manifest defaults")
        return true
    }

    fun syncBackgroundRunners(fireInstallForExtId: String? = null) {
        val active = _extensions.value.filter { ext ->
            ext.enabled && (ext.backgroundScripts.isNotEmpty() || !ext.backgroundPage.isNullOrBlank())
        }
        val activeIds = active.map { it.id }.toSet()
        for (existingId in bgWebViews.keys.toList()) {
            if (existingId !in activeIds) {
                stopBackgroundRunner(existingId)
            }
        }
        for (ext in active) {
            val existingWv = bgWebViews[ext.id]
            if (existingWv != null) {
                if (fireInstallForExtId == ext.id) {
                    existingWv.post {
                        existingWv.evaluateJavascript("window.__atFireOnInstalled && window.__atFireOnInstalled('install');", null)
                    }
                }
            } else {
                runCatching {
                    bgReadyFlags[ext.id] = false
                    val wv = createWorkerContextWebView(
                        ext = ext,
                        markBgReadyOnFinish = true,
                        fireInstallOnLoad = (fireInstallForExtId == ext.id)
                    )
                    bgWebViews[ext.id] = wv
                    bgContainer.addView(wv, FrameLayout.LayoutParams(1, 1))
                    val targetPage = if (!ext.backgroundPage.isNullOrBlank()) {
                        cleanRelativePath(ext.backgroundPage)
                    } else {
                        "_bg_runtime.html"
                    }
                    wv.loadUrl("https://$VIRTUAL_ASSET_HOST/${ext.id}/$targetPage")
                    emitLog(0, "INFO", "[Ext:${ext.name}] Background runtime started")
                }
            }
        }
    }

    private fun stopBackgroundRunner(extId: String) {
        bgReadyFlags.remove(extId)
        pendingBgMessages.remove(extId)
        val wv = bgWebViews.remove(extId)
        if (wv != null) {
            mainHandler.post {
                bgContainer.removeView(wv)
                runCatching {
                    wv.stopLoading()
                    wv.destroy()
                }
            }
        }
        closeOffscreenWebView(extId)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWorkerContextWebView(
        ext: InstalledExtension,
        markBgReadyOnFinish: Boolean = false,
        markOffscreenReadyOnFinish: Boolean = false,
        fireInstallOnLoad: Boolean = false
    ): WebView {
        val shimScript = buildExtensionRuntimeShimJs(ext, true)
        val webView = WebView(context)
        webView.setBackgroundColor(0)
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching { webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, false) }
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
            @Suppress("DEPRECATION")
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            val ua = userAgentString ?: ""
            userAgentString = ua.replace("; wv)", ")").replace(" wv", "")
        }
        runCatching {
            val cm = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getOrCreateProfile("meta_workers").cookieManager
            } else {
                CookieManager.getInstance()
            }
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(webView, true)
        }
        webView.addJavascriptInterface(ExtensionJsBridge(-1, this), "__AT_EXT_BRIDGE__")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(webView, shimScript, setOf("*"))
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    emitLog(
                        0,
                        "ERROR",
                        "[Ext:${ext.name}] ${consoleMessage.message()} (line ${consoleMessage.lineNumber()})"
                    )
                }
                return super.onConsoleMessage(consoleMessage)
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return interceptRequest(request)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript(shimScript, null)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                view.postDelayed({
                    if (markBgReadyOnFinish) {
                        val storageEmpty = loadStorageMap(ext.id).isEmpty()
                        if (fireInstallOnLoad || storageEmpty) {
                            view.evaluateJavascript("window.__atFireOnInstalled && window.__atFireOnInstalled('install');", null)
                        } else {
                            view.evaluateJavascript("window.__atFireOnStartup && window.__atFireOnStartup();", null)
                        }
                        if (bgWebViews[ext.id] == view && bgReadyFlags[ext.id] != true) {
                            bgReadyFlags[ext.id] = true
                            flushPendingBgMessages(ext.id)
                            emitLog(0, "INFO", "[Ext:${ext.name}] Background ready")
                        }
                    }
                    if (markOffscreenReadyOnFinish && offscreenWebViews[ext.id] == view) {
                        offscreenReadyFlags[ext.id] = true
                        flushPendingOffscreenMessages(ext.id)
                    }
                }, 140L)
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: android.webkit.RenderProcessGoneDetail
            ): Boolean {
                mainHandler.post {
                    if (bgWebViews[ext.id] == view) {
                        bgWebViews.remove(ext.id)
                        bgReadyFlags[ext.id] = false
                        bgContainer.removeView(view)
                        runCatching { view.destroy() }

                        val now = System.currentTimeMillis()
                        val prevTs = bgCrashTimestamps[ext.id] ?: 0L
                        val count = if (now - prevTs < 20_000L) (bgCrashCounts[ext.id] ?: 0) + 1 else 1
                        bgCrashTimestamps[ext.id] = now
                        bgCrashCounts[ext.id] = count

                        if (count <= 3) {
                            emitLog(
                                0,
                                "WARN",
                                "[Ext:${ext.name}] Background worker renderer restarted (didCrash=${detail.didCrash()})"
                            )
                            mainHandler.postDelayed({ syncBackgroundRunners() }, count * 500L)
                        } else {
                            emitLog(
                                0,
                                "WARN",
                                "[Ext:${ext.name}] Background renderer crashed repeatedly; paused to protect memory."
                            )
                        }
                    } else if (offscreenWebViews[ext.id] == view) {
                        offscreenWebViews.remove(ext.id)
                        offscreenReadyFlags.remove(ext.id)
                        bgContainer.removeView(view)
                        runCatching { view.destroy() }
                    }
                }
                return true
            }
        }
        return webView
    }

    fun openOffscreenWebView(extId: String, relUrl: String) {
        val ext = _extensions.value.firstOrNull { it.id == extId } ?: return
        mainHandler.post {
            closeOffscreenWebView(extId)
            runCatching {
                offscreenReadyFlags[extId] = false
                val afterHost = relUrl.substringAfter("$VIRTUAL_ASSET_HOST/$extId/", relUrl)
                val decoded = Uri.decode(afterHost)
                val cleanRel = cleanRelativePath(decoded)
                val wv = createWorkerContextWebView(ext = ext, markOffscreenReadyOnFinish = true)
                offscreenWebViews[extId] = wv
                bgContainer.addView(wv, FrameLayout.LayoutParams(1, 1))
                wv.loadUrl("https://$VIRTUAL_ASSET_HOST/$extId/$cleanRel")
                emitLog(0, "INFO", "[Ext:${ext.name}] Offscreen document loaded ($cleanRel)")
            }
        }
    }

    fun closeOffscreenWebView(extId: String) {
        offscreenReadyFlags.remove(extId)
        pendingOffscreenMessages.remove(extId)
        val wv = offscreenWebViews.remove(extId)
        if (wv != null) {
            mainHandler.post {
                bgContainer.removeView(wv)
                runCatching {
                    wv.stopLoading()
                    wv.destroy()
                }
            }
        }
    }

    fun hasOffscreenWebView(extId: String): Boolean = offscreenWebViews.containsKey(extId)

    private fun flushPendingBgMessages(extId: String) {
        val queue = pendingBgMessages[extId] ?: return
        while (true) {
            val item = queue.poll() ?: return
            dispatchRuntimeMessageToBackground(
                extId = extId,
                slotIndex = item.slotIndex,
                reqId = item.reqId,
                messageJson = item.msgJson,
                frameId = item.frameId,
                frameUrl = item.frameUrl
            )
        }
    }

    private fun flushPendingOffscreenMessages(extId: String) {
        val queue = pendingOffscreenMessages[extId] ?: return
        val offWv = offscreenWebViews[extId] ?: return
        while (true) {
            val item = queue.poll() ?: return
            val activeIdx = (onActiveTabIndexProvider?.invoke() ?: 0).coerceIn(0, 3)
            val topUrl = onTabUrlsProvider?.invoke()?.getOrNull(item.slotIndex.coerceIn(0, 3)) ?: "about:blank"
            val callJs =
                "window.__atDispatchBgMessage && window.__atDispatchBgMessage(${JSONObject.quote(item.reqId)}, ${item.slotIndex}, ${JSONObject.quote(item.msgJson)}, ${item.frameId}, ${JSONObject.quote(item.frameUrl)}, ${JSONObject.quote(topUrl)}, $activeIdx);"
            offWv.post { offWv.evaluateJavascript(callJs, null) }
        }
    }

    fun dispatchRuntimeMessageToBackground(
        extId: String,
        slotIndex: Int,
        reqId: String,
        messageJson: String,
        frameId: Int = 0,
        frameUrl: String = ""
    ) {
        val bgWv = bgWebViews[extId]
        val offWv = offscreenWebViews[extId]
        val isBgReady = bgWv != null && bgReadyFlags[extId] == true
        val isOffReady = offWv != null && offscreenReadyFlags[extId] == true
        val hasBgSpec = _extensions.value.any { ext ->
            ext.id == extId && ext.enabled && (ext.backgroundScripts.isNotEmpty() || !ext.backgroundPage.isNullOrBlank())
        }

        if (!isBgReady && !isOffReady && (bgWv != null || hasBgSpec)) {
            val q = pendingBgMessages.getOrPut(extId) { ConcurrentLinkedQueue() }
            while (q.size >= 64) q.poll()
            q.add(PendingBgMessage(slotIndex, reqId, messageJson, frameId, frameUrl))
            if (bgWv == null) {
                mainHandler.post { syncBackgroundRunners() }
            }
            return
        }

        val targets = mutableListOf<WebView>()
        if (bgWv != null && isBgReady) targets.add(bgWv)

        var queuedOffscreen = 0
        if (offWv != null) {
            if (isOffReady) {
                targets.add(offWv)
            } else {
                val oq = pendingOffscreenMessages.getOrPut(extId) { ConcurrentLinkedQueue() }
                while (oq.size >= 64) oq.poll()
                oq.add(PendingBgMessage(slotIndex, reqId, messageJson, frameId, frameUrl))
                queuedOffscreen = 1
            }
        }

        val totalExpected = targets.size + queuedOffscreen
        if (totalExpected == 0) {
            resolveRuntimeReply(extId, slotIndex, reqId, "null")
            return
        }

        val activeIdx = (onActiveTabIndexProvider?.invoke() ?: 0).coerceIn(0, 3)
        val effectiveSlot = if (slotIndex in 0 until 4) slotIndex else activeIdx
        val topUrl = onTabUrlsProvider?.invoke()?.getOrNull(effectiveSlot) ?: "about:blank"

        if (pendingDispatches.size > 200) {
            val it = pendingDispatches.keys.iterator()
            var evicted = 0
            while (it.hasNext() && evicted < 50) {
                it.next()
                it.remove()
                evicted++
            }
        }
        pendingDispatches[reqId] = PendingDispatch(extId, slotIndex, AtomicInteger(totalExpected))

        val callJs =
            "window.__atDispatchBgMessage && window.__atDispatchBgMessage(${JSONObject.quote(reqId)}, $slotIndex, ${JSONObject.quote(messageJson)}, $frameId, ${JSONObject.quote(frameUrl)}, ${JSONObject.quote(topUrl)}, $activeIdx);"
        for (target in targets) {
            target.post { target.evaluateJavascript(callJs, null) }
        }
    }

    fun notifyTabLifecycle(slotIndex: Int, status: String, url: String) {
        if (slotIndex !in 0 until 4 || !url.startsWith("http")) return
        val tabId = slotIndex + 1000
        val activeIdx = (onActiveTabIndexProvider?.invoke() ?: 0).coerceIn(0, 3)
        val js =
            "window.__atNotifyTabEvent && window.__atNotifyTabEvent($tabId, $slotIndex, ${JSONObject.quote(status)}, ${JSONObject.quote(url)}, ${slotIndex == activeIdx});"
        for (wv in bgWebViews.values) {
            wv.post { wv.evaluateJavascript(js, null) }
        }
    }

    fun onBackgroundRuntimeReply(extId: String, targetTabIndex: Int, reqId: String, replyJson: String) {
        val dispatch = pendingDispatches[reqId]
        if (dispatch == null) {
            if (replyJson != "__NO_HANDLER__") {
                resolveRuntimeReply(extId, targetTabIndex, reqId, replyJson)
            }
            return
        }
        if (replyJson == "__NO_HANDLER__") {
            if (dispatch.remaining.decrementAndGet() <= 0 && dispatch.resolved.compareAndSet(false, true)) {
                pendingDispatches.remove(reqId)
                resolveRuntimeReply(extId, targetTabIndex, reqId, "null")
            }
        } else if (dispatch.resolved.compareAndSet(false, true)) {
            pendingDispatches.remove(reqId)
            resolveRuntimeReply(extId, targetTabIndex, reqId, replyJson)
        }
    }

    private fun resolveRuntimeReply(extId: String, slotIndex: Int, reqId: String, replyJson: String) {
        if (resolvedRuntimeReplies.size > 500) {
            val it = resolvedRuntimeReplies.keys.iterator()
            var evicted = 0
            while (it.hasNext() && evicted < 150) {
                it.next()
                it.remove()
                evicted++
            }
        }
        resolvedRuntimeReplies[reqId] = replyJson
        if (slotIndex in 0 until 4) {
            onResolveTabRuntimeMessage?.invoke(slotIndex, extId, reqId, replyJson)
            return
        }
        val js =
            "window.__atResolveRuntimeReply && window.__atResolveRuntimeReply(${JSONObject.quote(extId)}, ${JSONObject.quote(reqId)}, ${JSONObject.quote(replyJson)});"
        activePopupRef?.get()?.let { (popupExtId, wv) ->
            if (popupExtId == extId) {
                wv.post { wv.evaluateJavascript(js, null) }
            }
        }
        bgWebViews[extId]?.let { wv -> wv.post { wv.evaluateJavascript(js, null) } }
        offscreenWebViews[extId]?.let { wv -> wv.post { wv.evaluateJavascript(js, null) } }
    }

    fun takeRuntimeReply(reqId: String): String? = resolvedRuntimeReplies.remove(reqId)

    fun dispatchMessageToTab(
        extId: String,
        targetTabIndex: Int,
        reqId: String,
        messageJson: String,
        targetFrameId: Int = -1
    ) {
        val activeIdx = (onActiveTabIndexProvider?.invoke() ?: 0).coerceIn(0, 3)
        val slot = if (targetTabIndex in 0 until 4) targetTabIndex else activeIdx
        onDispatchToTab?.invoke(slot, extId, reqId, targetFrameId, messageJson)
    }

    fun queryTabsJson(): String {
        val urls = onTabUrlsProvider?.invoke() ?: List(4) { "about:blank" }
        val activeIdx = (onActiveTabIndexProvider?.invoke() ?: 0).coerceIn(0, (urls.size - 1).coerceAtLeast(0))
        val arr = JSONArray()
        for (i in urls.indices) {
            arr.put(
                JSONObject().apply {
                    put("id", i + 1000)
                    put("windowId", 1)
                    put("index", i)
                    put("active", i == activeIdx)
                    put("highlighted", i == activeIdx)
                    put("status", "complete")
                    put("url", urls[i])
                }
            )
        }
        return arr.toString()
    }

    fun captureVisibleTabAsync(extId: String, reqId: String, tabId: Int, format: String, quality: Int) {
        val activeIdx = (onActiveTabIndexProvider?.invoke() ?: 0).coerceIn(0, 3)
        val slot = if (tabId >= 1000) (tabId - 1000) % 4 else activeIdx
        val provider = onCaptureTabProvider
        if (provider == null) {
            resolveRuntimeReply(extId, -1, reqId, "null")
        } else {
            provider.invoke(slot, format, quality) { dataUrl ->
                val reply = if (dataUrl.isNullOrBlank()) "null" else JSONObject.quote(dataUrl)
                resolveRuntimeReply(extId, -1, reqId, reply)
            }
        }
    }

    fun getContextsJson(extId: String, filterJson: String): String {
        val filter = runCatching { JSONObject(filterJson) }.getOrNull()
        val wantedTypes = filter?.optJSONArray("contextTypes")?.let { arr ->
            (0 until arr.length()).map { arr.optString(it).uppercase(Locale.US) }.toSet()
        } ?: emptySet()

        val arr = JSONArray()
        if (bgWebViews.containsKey(extId) && (wantedTypes.isEmpty() || "BACKGROUND" in wantedTypes)) {
            arr.put(
                JSONObject().apply {
                    put("contextType", "BACKGROUND")
                    put("contextId", "bg_$extId")
                    put("documentUrl", "https://$VIRTUAL_ASSET_HOST/$extId/_bg_runtime.html")
                    put("documentOrigin", VIRTUAL_ASSET_ORIGIN)
                }
            )
        }
        if (offscreenWebViews.containsKey(extId) && (wantedTypes.isEmpty() || "OFFSCREEN_DOCUMENT" in wantedTypes)) {
            val docUrl = offscreenWebViews[extId]?.url ?: "https://$VIRTUAL_ASSET_HOST/$extId/offscreen.html"
            arr.put(
                JSONObject().apply {
                    put("contextType", "OFFSCREEN_DOCUMENT")
                    put("contextId", "offscreen_$extId")
                    put("documentUrl", docUrl)
                    put("documentOrigin", VIRTUAL_ASSET_ORIGIN)
                }
            )
        }
        val popupPair = activePopupRef?.get()
        if (popupPair?.first == extId && (wantedTypes.isEmpty() || "POPUP" in wantedTypes)) {
            val docUrl = popupPair.second.url ?: "https://$VIRTUAL_ASSET_HOST/$extId/popup.html"
            arr.put(
                JSONObject().apply {
                    put("contextType", "POPUP")
                    put("contextId", "popup_$extId")
                    put("documentUrl", docUrl)
                    put("documentOrigin", VIRTUAL_ASSET_ORIGIN)
                }
            )
        }
        return arr.toString()
    }

    fun executeNativeFetchAsync(
        extId: String,
        reqId: String,
        url: String,
        method: String,
        headersJson: String,
        body: String,
        bodyIsBase64: Boolean = false
    ) {
        scope.launch {
            val resultJson = try {
                val hMap = linkedMapOf<String, String>()
                val hObj = runCatching { JSONObject(headersJson) }.getOrNull()
                if (hObj != null) {
                    val keys = hObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        hMap[k] = hObj.optString(k)
                    }
                }
                val resp = NativeHttpClient.execute(url, method, hMap, body, bodyIsBase64)
                val b64 = Base64.encodeToString(resp.bodyBytes, Base64.NO_WRAP)
                JSONObject().apply {
                    put("status", resp.status)
                    put("statusText", resp.statusText)
                    put("bodyText", resp.bodyText)
                    put("bodyBase64", b64)
                    put("contentType", resp.headers["content-type"] ?: "application/octet-stream")
                    put("headers", JSONObject(resp.headers))
                }.toString()
            } catch (t: Throwable) {
                JSONObject().apply {
                    put("error", t.message ?: "Fetch failed")
                }.toString()
            }

            if (resolvedFetchReplies.size > 200) {
                val it = resolvedFetchReplies.keys.iterator()
                var evicted = 0
                while (it.hasNext() && evicted < 80) {
                    it.next()
                    it.remove()
                    evicted++
                }
            }
            resolvedFetchReplies[reqId] = resultJson
            val evalJs =
                "window.__atResolveNativeFetch && window.__atResolveNativeFetch(${JSONObject.quote(reqId)}, ${JSONObject.quote(resultJson)});"
            bgWebViews[extId]?.let { wv -> wv.post { wv.evaluateJavascript(evalJs, null) } }
            offscreenWebViews[extId]?.let { wv -> wv.post { wv.evaluateJavascript(evalJs, null) } }
            activePopupRef?.get()?.let { (popupExtId, wv) ->
                if (popupExtId == extId) {
                    wv.post { wv.evaluateJavascript(evalJs, null) }
                }
            }
        }
    }

    fun takeFetchReply(reqId: String): String? = resolvedFetchReplies.remove(reqId)

    fun evalAssetInMainFrame(slotIndex: Int, extId: String, relPath: String) {
        evalRuleInMainFrame(slotIndex, extId, JSONArray().put(relPath).toString())
    }

    fun evalRuleInMainFrame(slotIndex: Int, extId: String, filesJson: String) {
        if (slotIndex !in 0 until 4) return
        val ext = _extensions.value.firstOrNull { it.id == extId && it.enabled } ?: return
        val filesArr = runCatching { JSONArray(filesJson) }.getOrNull() ?: return
        val combined = StringBuilder()
        for (i in 0 until filesArr.length()) {
            val rel = filesArr.optString(i)
            val code = readTextAsset(extId, rel)
            if (code != null) {
                combined.append(sanitizeJsLineSeparators(code)).append("\n;\n")
            }
        }
        if (combined.isEmpty()) return

        val manifestObj = runCatching { JSONObject(ext.manifestJson) }.getOrNull()
            ?: JSONObject().put("name", ext.name).put("version", ext.version)
        val i18nMap = loadI18nMessages(ext)
        val wrapped = """
      (function(){
        try {
          var __c = window.__atBuildChromeShim ? window.__atBuildChromeShim(${JSONObject.quote(extId)}, ${sanitizeJsLineSeparators(manifestObj.toString())}, ${sanitizeJsLineSeparators(i18nMap.toString())}, false) : (window.chrome || {});
          var __w = window.__atScopedWorker || window.Worker;
          var __f = window.__atScopedFetch || window.fetch;
          (function(chrome, browser, Worker, fetch){
            $combined
          })(__c, __c, __w, __f);
        } catch(e) {
          try { window.__AT_EXT_BRIDGE__ && window.__AT_EXT_BRIDGE__.logEvent(${JSONObject.quote(extId)}, 'ERROR', 'MainFrameEval error: ' + (e && e.message || e)); } catch(_){}
        }
      })();
        """.trimIndent()
        onEvaluateInMainFrame?.invoke(slotIndex, wrapped)
    }

    fun manageDynamicContentScripts(extId: String, action: String, payloadJson: String): String {
        val list = dynamicContentScripts.getOrPut(extId) { mutableListOf() }
        synchronized(list) {
            when (action.lowercase(Locale.US)) {
                "register", "update" -> {
                    val arr = runCatching { JSONArray(payloadJson) }.getOrNull() ?: return "[]"
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val dId = obj.optString("id").ifBlank { "dyn_${i}_${System.currentTimeMillis()}" }
                        list.removeAll { it.dynamicId == dId }
                        val matches = jsonToList(obj.optJSONArray("matches"))
                        val excludes = jsonToList(obj.optJSONArray("excludeMatches"))
                        val js = jsonToList(obj.optJSONArray("js")).map { cleanRelativePath(it) }
                        val css = jsonToList(obj.optJSONArray("css")).map { cleanRelativePath(it) }
                        val runAt = obj.optString("runAt", "document_idle")
                        val allFrames = obj.optBoolean("allFrames", false)
                        val matchOrigin = obj.optBoolean("matchOriginAsFallback", false)
                        list.add(
                            ContentScriptRule(
                                matches = matches,
                                excludeMatches = excludes,
                                jsFiles = js,
                                cssFiles = css,
                                runAt = runAt,
                                allFrames = allFrames,
                                matchAboutBlank = matchOrigin,
                                dynamicId = dId
                            )
                        )
                    }
                    bumpRevision()
                    return "[]"
                }
                "unregister" -> {
                    val obj = runCatching { JSONObject(payloadJson) }.getOrNull()
                    val ids = jsonToList(obj?.optJSONArray("ids")).toSet()
                    if (ids.isEmpty()) {
                        list.clear()
                    } else {
                        list.removeAll { it.dynamicId in ids }
                    }
                    bumpRevision()
                    return "[]"
                }
                "get" -> {
                    val arr = JSONArray()
                    for (cs in list) {
                        arr.put(
                            JSONObject().apply {
                                put("id", cs.dynamicId ?: "")
                                put("matches", JSONArray(cs.matches))
                                put("excludeMatches", JSONArray(cs.excludeMatches))
                                put("js", JSONArray(cs.jsFiles))
                                put("css", JSONArray(cs.cssFiles))
                                put("runAt", cs.runAt)
                                put("allFrames", cs.allFrames)
                            }
                        )
                    }
                    return arr.toString()
                }
                else -> return "[]"
            }
        }
    }

    fun manageDnrRules(extId: String, scopeType: String, action: String, payloadJson: String): String {
        val store = if (scopeType == "session") sessionDnrRules else dynamicDnrRules
        val list = store.getOrPut(extId) { mutableListOf() }
        synchronized(list) {
            when (action.lowercase(Locale.US)) {
                "update" -> {
                    val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return "[]"
                    val removeIds = mutableSetOf<Int>()
                    jsonToList(obj.optJSONArray("removeRuleIds")).mapNotNullTo(removeIds) { it.toIntOrNull() }
                    val remArr = obj.optJSONArray("removeRuleIds")
                    if (remArr != null) {
                        for (i in 0 until remArr.length()) {
                            removeIds.add(remArr.optInt(i))
                        }
                    }
                    if (removeIds.isNotEmpty()) {
                        list.removeAll { it.first in removeIds }
                    }
                    val addRules = obj.optJSONArray("addRules")
                    if (addRules != null) {
                        for (i in 0 until addRules.length()) {
                            val rObj = addRules.optJSONObject(i) ?: continue
                            val id = rObj.optInt("id", i + 1)
                            val act = rObj.optJSONObject("action") ?: continue
                            if (!act.optString("type").equals("redirect", ignoreCase = true)) continue
                            val addOrReplace = act.optJSONObject("redirect")
                                ?.optJSONObject("transform")
                                ?.optJSONObject("queryTransform")
                                ?.optJSONArray("addOrReplaceParams")
                                ?: continue
                            val qParams = linkedMapOf<String, String>()
                            for (k in 0 until addOrReplace.length()) {
                                val pObj = addOrReplace.optJSONObject(k) ?: continue
                                val pKey = pObj.optString("key")
                                val pVal = pObj.optString("value")
                                if (!pKey.isNullOrBlank()) qParams[pKey] = pVal
                            }
                            if (qParams.isEmpty()) continue
                            val cond = rObj.optJSONObject("condition") ?: continue
                            val regexFilter = cond.optString("regexFilter").ifBlank {
                                val urlFilter = cond.optString("urlFilter")
                                if (!urlFilter.isNullOrBlank()) convertDnrUrlFilterToRegex(urlFilter) else ""
                            }
                            if (regexFilter.isBlank()) continue
                            val resTypes = jsonToList(cond.optJSONArray("resourceTypes"))
                            list.removeAll { it.first == id }
                            list.add(id to DnrQueryRedirectRule(regexFilter, resTypes, qParams))
                        }
                    }
                    bumpRevision()
                    return "[]"
                }
                "get" -> {
                    val arr = JSONArray()
                    for ((id, rule) in list) {
                        arr.put(
                            JSONObject().apply {
                                put("id", id)
                                put("condition", JSONObject().put("regexFilter", rule.regexFilter))
                            }
                        )
                    }
                    return arr.toString()
                }
                else -> return "[]"
            }
        }
    }

    fun clearTabFrames(slotIndex: Int) {
        if (slotIndex !in 0 until 4) return
        tabFrames.remove(slotIndex)
        val suffix = ":$slotIndex"
        for (k in runtimeKvTabScoped.keys.filter { it.endsWith(suffix) }) {
            runtimeKvTabScoped.remove(k)
        }
    }

    fun registerTabFrame(slotIndex: Int, frameId: Int, frameUrl: String, parentFrameId: Int) {
        if (slotIndex !in 0 until 4 || !frameUrl.startsWith("http")) return
        val map = tabFrames.getOrPut(slotIndex) { ConcurrentHashMap() }
        if (map.size > 64) map.clear()
        map[frameId] = TabFrameInfo(frameId, frameUrl, parentFrameId)
    }

    fun getTabFramesJson(tabId: Int): String {
        val activeIdx = (onActiveTabIndexProvider?.invoke() ?: 0).coerceIn(0, 3)
        val slot = if (tabId >= 1000) (tabId - 1000) % 4 else activeIdx
        val framesMap = tabFrames[slot]
        val arr = JSONArray()
        if (framesMap == null || !framesMap.containsKey(0)) {
            val topUrl = onTabUrlsProvider?.invoke()?.getOrNull(slot) ?: "about:blank"
            arr.put(
                JSONObject().apply {
                    put("frameId", 0)
                    put("parentFrameId", -1)
                    put("url", topUrl)
                    put("errorOccurred", false)
                }
            )
        }
        framesMap?.values?.sortedBy { it.frameId }?.forEach { info ->
            arr.put(
                JSONObject().apply {
                    put("frameId", info.frameId)
                    put("parentFrameId", info.parentFrameId)
                    put("url", info.url)
                    put("errorOccurred", false)
                }
            )
        }
        return arr.toString()
    }

    fun insertCssInTab(
        extId: String,
        targetTabId: Int,
        allFrames: Boolean,
        frameIdsJson: String,
        cssText: String,
        filesJson: String
    ) {
        val activeIdx = (onActiveTabIndexProvider?.invoke() ?: 0).coerceIn(0, 3)
        val slot = if (targetTabId >= 1000) (targetTabId - 1000) % 4 else activeIdx
        val ext = _extensions.value.firstOrNull { it.id == extId && it.enabled } ?: return

        val cssBuilder = StringBuilder()
        if (cssText.isNotBlank()) {
            cssBuilder.append(cssText).append("\n")
        }
        val filesArr = runCatching { JSONArray(filesJson) }.getOrNull()
        if (filesArr != null) {
            for (i in 0 until filesArr.length()) {
                val txt = readTextAsset(ext.id, filesArr.optString(i))
                if (txt != null) {
                    cssBuilder.append(txt).append("\n")
                }
            }
        }
        if (cssBuilder.isBlank()) return

        val frameIds = mutableListOf<Int>()
        runCatching {
            val arr = JSONArray(frameIdsJson)
            for (i in 0 until arr.length()) {
                frameIds.add(arr.optInt(i, -1))
            }
        }
        val targetSpecificNonTopFrame = frameIds.firstOrNull { it > 0 } ?: -1
        val runAllFrames = allFrames && targetSpecificNonTopFrame <= 0

        val js = """
      (function(){
        try {
          var host = document.head || document.body;
          if (!host) return;
          var st = document.createElement('style');
          st.textContent = ${JSONObject.quote(sanitizeJsLineSeparators(cssBuilder.toString()))};
          host.appendChild(st);
        } catch(_){}
      })();
        """.trimIndent()

        val executor = onExecuteScriptInTab
        if (executor != null) {
            executor.invoke(slot, extId, runAllFrames, targetSpecificNonTopFrame, js)
        } else {
            onEvaluateInMainFrame?.invoke(slot, js)
        }
    }

    fun executeScriptingInTab(
        extId: String,
        reqId: String,
        targetTabId: Int,
        allFrames: Boolean,
        frameIdsJson: String,
        funcStr: String,
        argsJson: String,
        filesJson: String
    ) {
        val activeIdx = (onActiveTabIndexProvider?.invoke() ?: 0).coerceIn(0, 3)
        val slot = if (targetTabId >= 1000) (targetTabId - 1000) % 4 else activeIdx
        val ext = _extensions.value.firstOrNull { it.id == extId && it.enabled }
        if (ext == null) {
            resolveRuntimeReply(extId, -1, reqId, "[]")
            return
        }

        val frameIds = mutableListOf<Int>()
        runCatching {
            val arr = JSONArray(frameIdsJson)
            for (i in 0 until arr.length()) {
                frameIds.add(arr.optInt(i, -1))
            }
        }
        val targetSpecificNonTopFrame = frameIds.firstOrNull { it > 0 } ?: -1
        val runAllFrames = allFrames && targetSpecificNonTopFrame <= 0
        val replyFrameFilter = if (targetSpecificNonTopFrame > 0) targetSpecificNonTopFrame else 0

        val manifestObj = runCatching { JSONObject(ext.manifestJson) }.getOrNull()
            ?: JSONObject().put("name", ext.name).put("version", ext.version)
        val i18nMap = loadI18nMessages(ext)
        val filesArr = runCatching { JSONArray(filesJson) }.getOrNull()

        val codeToRun = StringBuilder()
        if (filesArr != null && filesArr.length() > 0) {
            for (i in 0 until filesArr.length()) {
                val fPath = filesArr.optString(i)
                val txt = readTextAsset(extId, fPath)
                if (txt != null) {
                    codeToRun.append(sanitizeJsLineSeparators(txt)).append("\n;\n")
                }
            }
        }

        val reqIdQuoted = JSONObject.quote(reqId)
        val extIdQuoted = JSONObject.quote(extId)
        val manifestStr = sanitizeJsLineSeparators(manifestObj.toString())
        val i18nStr = sanitizeJsLineSeparators(i18nMap.toString())

        val js = when {
            codeToRun.isNotEmpty() -> """
        (function(){
          var __fid = Number(window.__atFrameId || 0);
          var __sendReply = function(val) {
            try {
              var B = window.__AT_EXT_BRIDGE__;
              if (B && B.replyRuntimeMessage && (__fid === $replyFrameFilter)) {
                B.replyRuntimeMessage($extIdQuoted, -1, $reqIdQuoted, JSON.stringify([{ frameId: __fid, result: val === undefined ? null : val }]));
              }
            } catch(_){}
          };
          try {
            var __c = window.__atBuildChromeShim ? window.__atBuildChromeShim($extIdQuoted, $manifestStr, $i18nStr, false) : (window.chrome || {});
            var __w = window.__atScopedWorker || window.Worker;
            var __f = window.__atScopedFetch || window.fetch;
            (function(chrome, browser, Worker, fetch){
              $codeToRun
            })(__c, __c, __w, __f);
            __sendReply(null);
          } catch(e) {
            try { window.__AT_EXT_BRIDGE__ && window.__AT_EXT_BRIDGE__.logEvent($extIdQuoted, 'ERROR', 'Scripting exec error: ' + (e && e.message || e)); } catch(_){}
            __sendReply(null);
          }
        })();
            """.trimIndent()

            funcStr.isNotBlank() -> {
                val safeArgs = argsJson.ifBlank { "[]" }
                """
        (function(){
          var __fid = Number(window.__atFrameId || 0);
          var __sendReply = function(val) {
            try {
              var B = window.__AT_EXT_BRIDGE__;
              if (B && B.replyRuntimeMessage && (__fid === $replyFrameFilter)) {
                B.replyRuntimeMessage($extIdQuoted, -1, $reqIdQuoted, JSON.stringify([{ frameId: __fid, result: val === undefined ? null : val }]));
              }
            } catch(_){}
          };
          try {
            var __c = window.__atBuildChromeShim ? window.__atBuildChromeShim($extIdQuoted, $manifestStr, $i18nStr, false) : (window.chrome || {});
            var __w = window.__atScopedWorker || window.Worker;
            var __f = window.__atScopedFetch || window.fetch;
            var __res = (function(chrome, browser, Worker, fetch){
              var __fn = ($funcStr);
              var __args = ${sanitizeJsLineSeparators(safeArgs)};
              return __fn.apply(null, __args);
            })(__c, __c, __w, __f);
            Promise.resolve(__res).then(function(v){ __sendReply(v); }, function(){ __sendReply(null); });
          } catch(e){
            try { window.__AT_EXT_BRIDGE__ && window.__AT_EXT_BRIDGE__.logEvent($extIdQuoted, 'ERROR', 'Scripting func error: ' + (e && e.message || e)); } catch(_){}
            __sendReply(null);
          }
        })();
                """.trimIndent()
            }

            else -> ""
        }

        if (js.isNotBlank()) {
            val executor = onExecuteScriptInTab
            if (executor != null) {
                executor.invoke(slot, extId, runAllFrames, targetSpecificNonTopFrame, js)
            } else {
                onEvaluateInMainFrame?.invoke(slot, js)
                resolveRuntimeReply(extId, -1, reqId, "[{\"frameId\":0,\"result\":null}]")
            }
        } else {
            resolveRuntimeReply(extId, -1, reqId, "[{\"frameId\":0,\"result\":null}]")
        }
    }

    fun maybeInterceptSubframeHtml(
        request: WebResourceRequest,
        cookieManager: CookieManager,
        slotIndex: Int,
        userAgent: String
    ): WebResourceResponse? {
        if (request.isForMainFrame || !request.method.equals("GET", ignoreCase = true)) return null
        val url = request.url?.toString() ?: ""
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null

        val lower = url.lowercase(Locale.US)
        val pathOnly = (request.url?.path ?: "").lowercase(Locale.US)
        val accept = request.requestHeaders["Accept"] ?: request.requestHeaders["accept"] ?: ""

        val isNonDocSubresource = pathOnly.endsWith(".js") ||
            pathOnly.endsWith(".mjs") ||
            pathOnly.endsWith(".css") ||
            pathOnly.endsWith(".png") ||
            pathOnly.endsWith(".jpg") ||
            pathOnly.endsWith(".jpeg") ||
            pathOnly.endsWith(".gif") ||
            pathOnly.endsWith(".webp") ||
            pathOnly.endsWith(".svg") ||
            pathOnly.endsWith(".woff") ||
            pathOnly.endsWith(".woff2") ||
            pathOnly.endsWith(".wasm") ||
            pathOnly.contains("/recaptcha/api2/payload") ||
            pathOnly.contains("/recaptcha/enterprise/payload") ||
            pathOnly.contains("/recaptcha/api2/reload") ||
            pathOnly.contains("/recaptcha/enterprise/reload") ||
            pathOnly.contains("/recaptcha/api2/userverify") ||
            pathOnly.contains("/recaptcha/enterprise/userverify") ||
            pathOnly.contains("/recaptcha/api2/clr") ||
            pathOnly.contains("/recaptcha/enterprise/clr") ||
            pathOnly.contains("/recaptcha/api2/replaceimage") ||
            pathOnly.contains("/recaptcha/enterprise/replaceimage") ||
            pathOnly.contains("/recaptcha/api2/log") ||
            pathOnly.contains("/recaptcha/enterprise/log") ||
            pathOnly.contains("/recaptcha/api2/webworker") ||
            pathOnly.contains("/recaptcha/enterprise/webworker")
        if (isNonDocSubresource) return null

        val isCaptchaDoc = pathOnly.contains("/recaptcha/") ||
            lower.contains("hcaptcha.com") ||
            lower.contains("challenges.cloudflare.com") ||
            lower.contains("fbsbx.com/captcha") ||
            lower.contains("facebook.com/captcha") ||
            lower.contains("meta.com/captcha")
        if (!isCaptchaDoc) return null

        val looksHtml = accept.contains("text/html", ignoreCase = true) || isCaptchaDoc
        if (!looksHtml) return null
        if (_extensions.value.none { it.enabled }) return null

        return try {
            val builder = Request.Builder().url(url)
            var hasUa = false
            var hasLang = false
            var hasAccept = false
            for ((k, v) in request.requestHeaders) {
                if (k.equals("Accept-Encoding", true) ||
                    k.equals("Host", true) ||
                    k.equals("Content-Length", true) ||
                    k.equals("Connection", true)
                ) {
                    continue
                }
                if (k.equals("User-Agent", true)) hasUa = true
                if (k.equals("Accept-Language", true)) hasLang = true
                if (k.equals("Accept", true)) hasAccept = true
                runCatching { builder.header(k, v) }
            }
            if (!hasUa) {
                val ua = userAgent.ifBlank {
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                }
                builder.header("User-Agent", ua)
            }
            if (!hasLang) builder.header("Accept-Language", "en-US,en;q=0.9")
            if (!hasAccept) builder.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")

            val cookie = cookieManager.getCookie(url)
            if (!cookie.isNullOrBlank()) {
                runCatching { builder.header("Cookie", cookie) }
            }

            val frameCookieJar = object : CookieJar {
                override fun loadForRequest(url: HttpUrl): List<Cookie> {
                    val raw = cookieManager.getCookie(url.toString()) ?: return emptyList()
                    if (raw.isBlank()) return emptyList()
                    return raw.split(";").mapNotNull { part ->
                        val trimmed = part.trim()
                        val eq = trimmed.indexOf('=')
                        if (eq <= 0) return@mapNotNull null
                        val name = trimmed.substring(0, eq).trim()
                        val value = trimmed.substring(eq + 1).trim()
                        if (name.isEmpty()) return@mapNotNull null
                        runCatching {
                            Cookie.Builder().name(name).value(value).domain(url.host).path("/").build()
                        }.getOrNull()
                    }
                }

                override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                    val uStr = url.toString()
                    for (c in cookies) {
                        runCatching { cookieManager.setCookie(uStr, c.toString()) }
                    }
                }
            }

            NativeHttpClient.client.newBuilder()
                .cookieJar(frameCookieJar)
                .build()
                .newCall(builder.build())
                .execute()
                .use { response ->
                    val finalUrl = response.request.url.toString()
                    for (sc in response.headers("Set-Cookie")) {
                        if (sc.isBlank()) continue
                        cookieManager.setCookie(url, sc)
                        if (finalUrl != url) {
                            cookieManager.setCookie(finalUrl, sc)
                        }
                    }
                    val contentType = response.header("Content-Type") ?: ""
                    if (response.isSuccessful && contentType.contains("text/html", ignoreCase = true)) {
                        val bodyStr = response.body?.string() ?: return null
                        val stripped = Regex(
                            "<meta[^>]*http-equiv\\s*=\\s*[\"']?Content-Security-Policy[\"']?[^>]*>",
                            RegexOption.IGNORE_CASE
                        ).replace(bodyStr, "")
                        return WebResourceResponse(
                            "text/html",
                            "UTF-8",
                            200,
                            "OK",
                            emptyMap(),
                            ByteArrayInputStream(stripped.toByteArray(Charsets.UTF_8))
                        )
                    }
                    if (isCaptchaDoc) {
                        emitLog(
                            slotIndex,
                            "WARN",
                            "[ExtSubframe] Captcha frame HTTP ${response.code} ($contentType) for ${pathOnly.take(40)}"
                        )
                    }
                    null
                }
        } catch (t: Throwable) {
            if (isCaptchaDoc) {
                emitLog(
                    slotIndex,
                    "WARN",
                    "[ExtSubframe] Intercept failed for ${pathOnly.take(40)}: ${t.message}"
                )
            }
            null
        }
    }

    fun toggleExtension(extId: String, enabled: Boolean) {
        val updated = _extensions.value.map { ext ->
            if (ext.id == extId) ext.copy(enabled = enabled) else ext
        }
        _extensions.value = updated
        saveRegistry(updated)
        mainHandler.post {
            runCatching { syncBackgroundRunners() }
        }
        bumpRevision()
    }

    fun removeExtension(extId: String) {
        stopBackgroundRunner(extId)
        val target = _extensions.value.firstOrNull { it.id == extId }
        val updated = _extensions.value.filterNot { it.id == extId }
        _extensions.value = updated
        saveRegistry(updated)
        storageCaches.remove(extId)
        storageLocks.remove(extId)
        runtimeKvGlobal.remove(extId)
        for (k in runtimeKvTabScoped.keys.filter { it.startsWith("$extId:") }) {
            runtimeKvTabScoped.remove(k)
        }
        dynamicContentScripts.remove(extId)
        dynamicDnrRules.remove(extId)
        sessionDnrRules.remove(extId)
        if (target != null) {
            runCatching { File(target.directoryPath).deleteRecursively() }
        }
        bumpRevision()
    }

    fun trimMemory(level: Int) {
        if (level >= 10) {
            storageCaches.clear()
            trimMapToSize(resolvedRuntimeReplies, 50)
            trimMapToSize(resolvedFetchReplies, 50)
            trimMapToSize(pendingDispatches, 100)
        }
    }

    private fun <V> trimMapToSize(map: ConcurrentHashMap<String, V>, maxKeep: Int) {
        var excess = map.size - maxKeep
        if (excess <= 0) return
        val it = map.keys.iterator()
        while (it.hasNext() && excess > 0) {
            it.next()
            it.remove()
            excess--
        }
    }

    fun destroyAll() {
        for (extId in bgWebViews.keys.toList()) {
            stopBackgroundRunner(extId)
        }
        pendingDispatches.clear()
        resolvedRuntimeReplies.clear()
        resolvedFetchReplies.clear()
        tabFrames.clear()
        scope.cancel()
    }

    fun listExtensionFiles(ext: InstalledExtension): List<Pair<String, Long>> {
        val root = File(ext.directoryPath)
        if (!root.exists()) return emptyList()
        val prefix = root.absolutePath.trimEnd(File.separatorChar) + File.separator
        return root.walkTopDown()
            .filter { it.isFile }
            .map { f ->
                f.absolutePath.removePrefix(prefix).replace('\\', '/') to f.length()
            }
            .sortedBy { it.first }
            .toList()
    }

    fun readTextAsset(extId: String, relPath: String): String? {
        return readBytesAsset(extId, relPath)?.toString(Charsets.UTF_8)
    }

    fun readBytesAsset(extId: String, relPath: String): ByteArray? {
        val file = resolveAssetFile(extId, relPath) ?: return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    fun readAssetMeta(extId: String, relPath: String): String {
        val file = resolveAssetFile(extId, relPath)
        if (file == null) {
            return JSONObject().apply {
                put("ok", false)
                put("error", "Asset not found: $relPath")
            }.toString()
        }
        val size = file.length()
        val chunks = ((size + DEFAULT_CHUNK_SIZE - 1) / DEFAULT_CHUNK_SIZE).coerceAtLeast(1L)
        return JSONObject().apply {
            put("ok", true)
            put("size", size)
            put("mimeType", guessMimeType(relPath))
            put("chunkSize", DEFAULT_CHUNK_SIZE)
            put("chunks", chunks)
        }.toString()
    }

    fun readAssetChunkBase64(extId: String, relPath: String, offset: Long, length: Int): String {
        val file = resolveAssetFile(extId, relPath) ?: return ""
        val safeOffset = offset.coerceAtLeast(0L)
        val safeLen = length.coerceIn(1, 2_097_152)
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val total = raf.length()
                if (safeOffset >= total) return ""
                val buf = ByteArray(minOf(safeLen.toLong(), total - safeOffset).toInt())
                raf.seek(safeOffset)
                raf.readFully(buf)
                Base64.encodeToString(buf, Base64.NO_WRAP)
            }
        }.getOrDefault("")
    }

    private fun resolveAssetFile(extId: String, relPath: String): File? {
        val ext = _extensions.value.firstOrNull { it.id.equals(extId, ignoreCase = true) } ?: return null
        val decoded = Uri.decode(relPath.substringBefore('?').substringBefore('#'))
        val clean = cleanRelativePath(decoded)
        if (clean.isBlank()) return null
        val root = File(ext.directoryPath)
        val file = File(root, clean)
        if (!file.exists() || !file.isFile) return null
        val canonicalRoot = root.canonicalPath + File.separator
        val canonicalPath = file.canonicalPath
        return if (canonicalPath.startsWith(canonicalRoot)) file else null
    }

    fun interceptRequest(request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url ?: return null
        val host = uri.host?.lowercase(Locale.US) ?: return null
        if (host != VIRTUAL_ASSET_HOST) return null

        val corsHeaders = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS",
            "Access-Control-Allow-Headers" to "*",
            "Cross-Origin-Resource-Policy" to "cross-origin"
        )
        if (request.method.equals("OPTIONS", ignoreCase = true)) {
            return WebResourceResponse("text/plain", "utf-8", 204, "No Content", corsHeaders, ByteArrayInputStream(ByteArray(0)))
        }

        val rawPath = uri.path?.trimStart('/') ?: ""
        if (rawPath.isBlank()) return null
        val slashIdx = rawPath.indexOf('/')
        if (slashIdx <= 0 || slashIdx >= rawPath.length - 1) return null

        val extId = rawPath.substring(0, slashIdx)
        val relPath = rawPath.substring(slashIdx + 1)

        if (relPath.equals("_bg_runtime.html", ignoreCase = true)) {
            val ext = _extensions.value.firstOrNull { it.id.equals(extId, ignoreCase = true) } ?: return null
            val scriptsHtml = ext.backgroundScripts.joinToString("\n") { rel ->
                val cleanRel = cleanRelativePath(rel)
                val js = readTextAsset(ext.id, cleanRel) ?: ""
                val looksModule = ext.backgroundModule ||
                    Regex("(?m)^\\s*(?:import(?:\\s+|\\s*[{*'\"])|export(?:\\s+|\\s*[{*]))").containsMatchIn(js)
                val typeAttr = if (looksModule) " type=\"module\"" else ""
                "<script$typeAttr src=\"https://$VIRTUAL_ASSET_HOST/${ext.id}/$cleanRel\"></script>"
            }
            val html = """
        <!DOCTYPE html><html><head><meta charset="utf-8"></head><body>
        $scriptsHtml
        </body></html>
            """.trimIndent()
            return WebResourceResponse("text/html", "UTF-8", 200, "OK", corsHeaders, ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
        }

        val rawBytes = readBytesAsset(extId, relPath) ?: return null
        val mime = guessMimeType(relPath)
        val bytes = if (mime == "text/html") {
            Regex("<meta[^>]*http-equiv\\s*=\\s*[\"']?Content-Security-Policy[\"']?[^>]*>", RegexOption.IGNORE_CASE)
                .replace(String(rawBytes, Charsets.UTF_8), "")
                .toByteArray(Charsets.UTF_8)
        } else {
            rawBytes
        }
        val encoding = if (mime.startsWith("text/") ||
            mime == "application/javascript" ||
            mime == "application/json" ||
            mime == "image/svg+xml"
        ) {
            "UTF-8"
        } else {
            null
        }
        return WebResourceResponse(mime, encoding, 200, "OK", corsHeaders, ByteArrayInputStream(bytes))
    }

    private fun loadStorageMap(extId: String): ConcurrentHashMap<String, Any> {
        return storageCaches.getOrPut(extId) {
            val map = ConcurrentHashMap<String, Any>()
            val file = storageFileFor(extId)
            if (file.exists() && file.isFile) {
                runCatching {
                    val obj = JSONObject(file.readText(Charsets.UTF_8))
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = obj.get(k)
                        if (v != JSONObject.NULL) {
                            map[k] = v
                        }
                    }
                }
            }
            map
        }
    }

    private fun persistStorageMap(extId: String, map: ConcurrentHashMap<String, Any>) {
        val dir = File(baseDir, extId)
        if (!dir.exists()) return
        val obj = JSONObject()
        for ((k, v) in map) {
            obj.put(k, v)
        }
        storageFileFor(extId).writeText(obj.toString(), Charsets.UTF_8)
    }

    fun storageGet(extId: String, keysJson: String): String {
        synchronized(getStorageLock(extId)) {
            val store = loadStorageMap(extId)
            val out = JSONObject()
            val trimmed = keysJson.trim()
            if (trimmed.isEmpty() || trimmed == "null") {
                for ((k, v) in store) {
                    out.put(k, v)
                }
                return out.toString()
            }
            when {
                trimmed.startsWith("[") -> {
                    val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return "{}"
                    for (i in 0 until arr.length()) {
                        val k = arr.optString(i)
                        if (k.isNotEmpty() && store.containsKey(k)) {
                            out.put(k, store[k])
                        }
                    }
                }
                trimmed.startsWith("{") -> {
                    val defaults = runCatching { JSONObject(trimmed) }.getOrNull() ?: return "{}"
                    val keys = defaults.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        out.put(k, store[k] ?: defaults.get(k))
                    }
                }
                else -> {
                    val single = trimmed.trim('"')
                    if (single.isNotEmpty() && store.containsKey(single)) {
                        out.put(single, store[single])
                    }
                }
            }
            return out.toString()
        }
    }

    fun storageSet(extId: String, itemsJson: String): String {
        val incoming = runCatching { JSONObject(itemsJson) }.getOrNull() ?: return "{}"
        val changes = JSONObject()
        synchronized(getStorageLock(extId)) {
            val store = loadStorageMap(extId)
            val keys = incoming.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val newVal = incoming.get(k)
                val oldVal = store[k]
                val changeEntry = JSONObject()
                if (oldVal != null) changeEntry.put("oldValue", oldVal)
                if (newVal == JSONObject.NULL) {
                    store.remove(k)
                } else {
                    store[k] = newVal
                    changeEntry.put("newValue", newVal)
                }
                changes.put(k, changeEntry)
            }
            persistStorageMap(extId, store)
        }
        val changesStr = changes.toString()
        if (changes.length() > 0) {
            notifyStorageChangedEverywhere(extId, changesStr)
        }
        return changesStr
    }

    fun storageRemove(extId: String, keysJson: String): String {
        val trimmed = keysJson.trim()
        val keys = mutableListOf<String>()
        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val k = arr.optString(i)
                    if (k.isNotEmpty()) keys.add(k)
                }
            }
        } else {
            val single = trimmed.trim('"')
            if (single.isNotEmpty()) keys.add(single)
        }
        if (keys.isEmpty()) return "{}"

        val changes = JSONObject()
        synchronized(getStorageLock(extId)) {
            val store = loadStorageMap(extId)
            for (k in keys) {
                val oldVal = store.remove(k)
                if (oldVal != null) {
                    changes.put(k, JSONObject().put("oldValue", oldVal))
                }
            }
            persistStorageMap(extId, store)
        }
        val changesStr = changes.toString()
        if (changes.length() > 0) {
            notifyStorageChangedEverywhere(extId, changesStr)
        }
        return changesStr
    }

    fun storageClear(extId: String): String {
        val changes = JSONObject()
        synchronized(getStorageLock(extId)) {
            val store = loadStorageMap(extId)
            for ((k, v) in store) {
                changes.put(k, JSONObject().put("oldValue", v))
            }
            store.clear()
            persistStorageMap(extId, store)
        }
        val changesStr = changes.toString()
        if (changes.length() > 0) {
            notifyStorageChangedEverywhere(extId, changesStr)
        }
        return changesStr
    }

    private fun notifyStorageChangedEverywhere(extId: String, changesJson: String) {
        val bgJs =
            "window.__atNotifyStorageChanged && window.__atNotifyStorageChanged(${JSONObject.quote(extId)}, ${JSONObject.quote(changesJson)});"
        bgWebViews[extId]?.let { wv -> wv.post { wv.evaluateJavascript(bgJs, null) } }
        offscreenWebViews[extId]?.let { wv -> wv.post { wv.evaluateJavascript(bgJs, null) } }
        activePopupRef?.get()?.let { (popupExtId, wv) ->
            if (popupExtId == extId) {
                wv.post { wv.evaluateJavascript(bgJs, null) }
            }
        }
        onStorageChanged?.invoke(extId, changesJson)
    }

    fun handleRuntimeMessage(extId: String, tabIndex: Int, messageJson: String): String {
        val msg = runCatching { JSONObject(messageJson) }.getOrNull()
            ?: return JSONObject().put("ok", false).put("error", "Invalid message JSON").toString()
        val op = msg.optString("type").ifBlank { msg.optString("action").ifBlank { msg.optString("cmd") } }
            .uppercase(Locale.US)
        val payload = msg.optJSONObject("label") ?: msg
        val tabSpecific = payload.optBoolean("tab_specific", msg.optBoolean("tab_specific", false))
        val key = payload.optString("key").ifBlank { msg.optString("key") }

        return when (op) {
            "KV_SET" -> {
                if (key.isBlank()) {
                    JSONObject().put("ok", false).put("error", "Missing key").toString()
                } else {
                    val value = when {
                        payload.has("value") -> payload.get("value")
                        msg.has("value") -> msg.get("value")
                        else -> JSONObject.NULL
                    }
                    val store = if (tabSpecific) {
                        runtimeKvTabScoped.getOrPut("$extId:$tabIndex") { ConcurrentHashMap() }
                    } else {
                        runtimeKvGlobal.getOrPut(extId) { ConcurrentHashMap() }
                    }
                    if (value == JSONObject.NULL) {
                        store.remove(key)
                    } else {
                        store[key] = value
                    }
                    JSONObject().apply {
                        put("status", "success")
                        put("ok", true)
                        put("key", key)
                        put("value", value)
                        put("tab_specific", tabSpecific)
                    }.toString()
                }
            }
            "KV_GET" -> {
                if (key.isBlank()) {
                    JSONObject().put("ok", false).put("error", "Missing key").toString()
                } else {
                    val store = if (tabSpecific) {
                        runtimeKvTabScoped["$extId:$tabIndex"]
                    } else {
                        runtimeKvGlobal[extId]
                    }
                    var found = store?.get(key)
                    if (found == null && !tabSpecific) {
                        found = loadStorageMap(extId)[key]
                    }
                    JSONObject().apply {
                        put("status", "success")
                        put("ok", true)
                        put("key", key)
                        put("value", found ?: JSONObject.NULL)
                        put("tab_specific", tabSpecific)
                    }.toString()
                }
            }
            else -> {
                JSONObject().apply {
                    put("status", "success")
                    put("ok", true)
                    put("received", true)
                }.toString()
            }
        }
    }

    fun buildDocumentStartScript(): String {
        val currentRev = _revision.value
        if (cachedDocStartRevision == currentRev && cachedDocStartScript.isNotEmpty()) {
            return cachedDocStartScript
        }
        val enabledExts = _extensions.value.filter { it.enabled }
        val script = compileDocumentStartScript(enabledExts)
        cachedDocStartScript = script
        cachedDocStartRevision = currentRev
        return script
    }

    fun buildPopupInitScript(extId: String): String {
        val ext = _extensions.value.firstOrNull { it.id == extId } ?: return ""
        return buildExtensionRuntimeShimJs(ext, false)
    }

    private fun compileDocumentStartScript(enabledExts: List<InstalledExtension>): String {
        if (enabledExts.isEmpty()) return "/* No active user extensions */"

        val allDnrRules = enabledExts.flatMap { ext ->
            val dyn = dynamicDnrRules[ext.id]?.map { it.second } ?: emptyList()
            val ses = sessionDnrRules[ext.id]?.map { it.second } ?: emptyList()
            (ext.dnrRedirectRules + dyn + ses).map { rule ->
                JSONObject().apply {
                    put("regexFilter", rule.regexFilter)
                    put("resourceTypes", JSONArray(rule.resourceTypes))
                    put("queryParams", JSONObject(rule.queryParams))
                }
            }
        }

        val sb = StringBuilder()
        sb.append("(function(){\n")
        if (allDnrRules.isNotEmpty()) {
            val dnrJson = sanitizeJsLineSeparators(JSONArray(allDnrRules).toString())
            sb.append(ExtensionJsShims.buildDnrHookJs(dnrJson)).append("\n")
        }
        sb.append(ExtensionJsShims.buildFetchAndWorkerFallbackJs()).append("\n")
        sb.append(ExtensionJsShims.buildSharedShimFactoryJs()).append("\n")

        for (ext in enabledExts) {
            val combinedRules = ext.contentScripts + (dynamicContentScripts[ext.id] ?: emptyList())
            if (combinedRules.isEmpty()) continue

            val manifestObj = runCatching { JSONObject(ext.manifestJson) }.getOrNull()
                ?: JSONObject().apply {
                    put("manifest_version", 3)
                    put("name", ext.name)
                    put("version", ext.version)
                    put("description", ext.description)
                }
            val i18nMap = loadI18nMessages(ext)

            sb.append("(function(){\n")
            sb.append("  var EXT_ID = ").append(JSONObject.quote(ext.id)).append(";\n")
            sb.append("  var EXT_MANIFEST = ").append(sanitizeJsLineSeparators(manifestObj.toString())).append(";\n")
            sb.append("  var EXT_I18N = ").append(sanitizeJsLineSeparators(i18nMap.toString())).append(";\n")
            sb.append("  var __extChrome = window.__atBuildChromeShim(EXT_ID, EXT_MANIFEST, EXT_I18N, false);\n")
            sb.append("  var __href = String(window.location.href || '');\n")
            sb.append("  var __isTop = (window === window.top);\n")

            combinedRules.forEachIndexed { ruleIdx, rule ->
                if (rule.matches.isEmpty()) return@forEachIndexed
                val matchesJson = sanitizeJsLineSeparators(JSONArray(rule.matches).toString())
                val excludesJson = sanitizeJsLineSeparators(JSONArray(rule.excludeMatches).toString())
                val incGlobsJson = sanitizeJsLineSeparators(JSONArray(rule.includeGlobs).toString())
                val excGlobsJson = sanitizeJsLineSeparators(JSONArray(rule.excludeGlobs).toString())

                sb.append("  (function(){\n")
                sb.append("    if (!").append(rule.allFrames).append(" && !__isTop) return;\n")
                sb.append("    if (!window.__atMatchesRule(__href, ").append(matchesJson).append(", ")
                    .append(excludesJson).append(", ").append(rule.matchAboutBlank).append(", ")
                    .append(incGlobsJson).append(", ").append(excGlobsJson).append(")) return;\n")

                val cssBlock = StringBuilder()
                for (cssRel in rule.cssFiles) {
                    val cssText = readTextAsset(ext.id, cssRel) ?: continue
                    val safeId = Regex("[^a-zA-Z0-9_]").replace("__atCss_${ext.id}_${ruleIdx}_$cssRel", "_")
                    cssBlock.append(
                        """
            (function(){
              var injectCss = function(){
                try {
                  if (document.getElementById('$safeId')) return true;
                  var host = document.head || document.body;
                  if (!host) return false;
                  var st = document.createElement('style');
                  st.id = '$safeId';
                  st.textContent = ${JSONObject.quote(sanitizeJsLineSeparators(cssText))};
                  host.appendChild(st);
                  return true;
                } catch(e){ return false; }
              };
              if (!injectCss()) {
                var __obs = null;
                var __tryCss = function() {
                  if (injectCss() && __obs) { try { __obs.disconnect(); } catch(_){} __obs = null; }
                };
                if (typeof MutationObserver === 'function' && document.documentElement) {
                  try {
                    __obs = new MutationObserver(__tryCss);
                    __obs.observe(document.documentElement, { childList: true });
                  } catch(_){}
                }
                document.addEventListener('DOMContentLoaded', __tryCss, { once: true });
              }
            })();
                        """.trimIndent()
                    ).append("\n")
                }

                val ruleKey = Regex("[^a-zA-Z0-9_]").replace("__atRuleRan_${ext.id}_$ruleIdx", "_")
                val validFiles = rule.jsFiles.mapNotNull { rel ->
                    readBytesAsset(ext.id, rel)?.let { rel to it }
                }

                val jsRunner = StringBuilder()
                jsRunner.append(cssBlock)
                if (validFiles.isNotEmpty()) {
                    val totalRuleBytes = validFiles.sumOf { it.second.size }
                    val hasLargeFile = validFiles.any { it.second.size > INLINE_SCRIPT_MAX_BYTES }
                    val moduleRegex = Regex("(?m)^\\s*(?:import(?:\\s+|\\s*[{*'\"])|export(?:\\s+|\\s*[{*]))")
                    val hasModuleSyntax = validFiles.any { (_, bytes) ->
                        val head = String(bytes.take(minOf(bytes.size, 8192)).toByteArray(), Charsets.UTF_8)
                        moduleRegex.containsMatchIn(head)
                    }

                    jsRunner.append("if (!window['$ruleKey']) {\n")
                    jsRunner.append("  window['$ruleKey'] = true;\n")
                    jsRunner.append("  var __B = window.__AT_EXT_BRIDGE__;\n")
                    jsRunner.append("  try {\n")
                    jsRunner.append("    if (!__isTop && /recaptcha|hcaptcha|turnstile|arkose/i.test(__href) && __B && __B.logEvent) {\n")
                    jsRunner.append("      __B.logEvent(EXT_ID, 'INFO', 'Matched captcha frame: ' + __href.slice(0, 90));\n")
                    jsRunner.append("    }\n")
                    jsRunner.append("  } catch(_){}\n")

                    when {
                        hasModuleSyntax -> {
                            jsRunner.append("  try {\n")
                            jsRunner.append("    if (!window.chrome || typeof window.chrome !== 'object') window.chrome = {};\n")
                            jsRunner.append("    Object.assign(window.chrome, __extChrome);\n")
                            jsRunner.append("    if (!window.browser || typeof window.browser !== 'object') window.browser = {};\n")
                            jsRunner.append("    Object.assign(window.browser, __extChrome);\n")
                            jsRunner.append("  } catch(_){}\n")
                            for ((rel, _) in validFiles) {
                                val assetUrl = "https://$VIRTUAL_ASSET_HOST/${ext.id}/${cleanRelativePath(rel)}"
                                jsRunner.append("  (function(){\n")
                                jsRunner.append("    var appendMod = function(){\n")
                                jsRunner.append("      var host = document.head || document.body;\n")
                                jsRunner.append("      if (!host) return false;\n")
                                jsRunner.append("      var s = document.createElement('script');\n")
                                jsRunner.append("      s.type = 'module';\n")
                                jsRunner.append("      s.src = ").append(JSONObject.quote(assetUrl)).append(";\n")
                                jsRunner.append("      host.appendChild(s);\n")
                                jsRunner.append("      return true;\n")
                                jsRunner.append("    };\n")
                                jsRunner.append("    if (!appendMod()) document.addEventListener('DOMContentLoaded', appendMod, { once: true });\n")
                                jsRunner.append("  })();\n")
                            }
                        }
                        hasLargeFile || totalRuleBytes > INLINE_SCRIPT_MAX_BYTES -> {
                            val validFileNamesJson = sanitizeJsLineSeparators(JSONArray(validFiles.map { it.first }).toString())
                            jsRunner.append("  var __runRuleBridge = function(retryCount){\n")
                            jsRunner.append("    var __br = window.__AT_EXT_BRIDGE__;\n")
                            jsRunner.append("    if (!__br || !__br.readTextAsset) {\n")
                            jsRunner.append("      if ((retryCount || 0) < 20) { setTimeout(function(){ __runRuleBridge((retryCount || 0) + 1); }, 50); }\n")
                            jsRunner.append("      return;\n")
                            jsRunner.append("    }\n")
                            jsRunner.append("    try {\n")
                            jsRunner.append("      var __parts = [];\n")
                            for ((jsRel, bytes) in validFiles) {
                                if (bytes.size <= INLINE_SCRIPT_MAX_BYTES) {
                                    val inlineTxt = sanitizeJsLineSeparators(String(bytes, Charsets.UTF_8))
                                    jsRunner.append("      __parts.push(").append(JSONObject.quote(inlineTxt)).append(");\n")
                                } else {
                                    val varSuffix = Regex("[^a-zA-Z0-9_]").replace(jsRel, "_")
                                    jsRunner.append("      var __c_").append(varSuffix).append(" = __br.readTextAsset(EXT_ID, ").append(JSONObject.quote(jsRel)).append(");\n")
                                    jsRunner.append("      if (__c_").append(varSuffix).append(") __parts.push(__c_").append(varSuffix).append(");\n")
                                }
                            }
                            jsRunner.append("      var __combined = __parts.join('\\n;\\n');\n")
                            jsRunner.append("      if (__combined) {\n")
                            jsRunner.append("        try {\n")
                            jsRunner.append("          var __w = window.__atScopedWorker || window.Worker;\n")
                            jsRunner.append("          var __f = window.__atScopedFetch || window.fetch;\n")
                            jsRunner.append("          var __fn = new Function('chrome', 'browser', 'Worker', 'fetch', __combined);\n")
                            jsRunner.append("          __fn(__extChrome, __extChrome, __w, __f);\n")
                            jsRunner.append("        } catch(evalErr) {\n")
                            jsRunner.append("          if (__isTop && __br.requestMainFrameEvalFiles) {\n")
                            jsRunner.append("            __br.requestMainFrameEvalFiles(EXT_ID, ").append(JSONObject.quote(validFileNamesJson)).append(");\n")
                            jsRunner.append("          } else {\n")
                            jsRunner.append("            throw evalErr;\n")
                            jsRunner.append("          }\n")
                            jsRunner.append("        }\n")
                            jsRunner.append("      }\n")
                            jsRunner.append("    } catch(e) { try { __br && __br.logEvent && __br.logEvent(EXT_ID, 'ERROR', 'Lazy CS error (rule $ruleIdx): ' + (e && e.message || e)); } catch(_){} }\n")
                            jsRunner.append("  };\n")
                            jsRunner.append("  __runRuleBridge(0);\n")
                        }
                        else -> {
                            jsRunner.append("  try {\n")
                            jsRunner.append("    var __w = window.__atScopedWorker || window.Worker;\n")
                            jsRunner.append("    var __f = window.__atScopedFetch || window.fetch;\n")
                            jsRunner.append("    (function(chrome, browser, Worker, fetch){\n")
                            for ((jsRel, bytes) in validFiles) {
                                val rawJs = sanitizeJsLineSeparators(String(bytes, Charsets.UTF_8))
                                jsRunner.append("      // --- ").append(jsRel).append(" ---\n")
                                jsRunner.append(rawJs).append("\n;\n")
                            }
                            jsRunner.append("    })(__extChrome, __extChrome, __w, __f);\n")
                            jsRunner.append("  } catch(e) { try { __B && __B.logEvent && __B.logEvent(EXT_ID, 'ERROR', 'CS error (rule $ruleIdx): ' + (e && e.message || e)); } catch(_){} }\n")
                        }
                    }
                    jsRunner.append("}\n")
                }

                when (rule.runAt) {
                    "document_start" -> sb.append(jsRunner)
                    "document_end" -> {
                        sb.append("    var __runDeferred = function(){\n")
                        sb.append(jsRunner)
                        sb.append("    };\n")
                        sb.append("    if (document.readyState === 'loading') {\n")
                        sb.append("      document.addEventListener('DOMContentLoaded', __runDeferred, { once: true });\n")
                        sb.append("      window.addEventListener('load', __runDeferred, { once: true });\n")
                        sb.append("    } else {\n")
                        sb.append("      __runDeferred();\n")
                        sb.append("    }\n")
                    }
                    else -> {
                        sb.append("    var __runDeferred = function(){\n")
                        sb.append(jsRunner)
                        sb.append("    };\n")
                        sb.append("    if (document.readyState === 'complete') {\n")
                        sb.append("      __runDeferred();\n")
                        sb.append("    } else {\n")
                        sb.append("      window.addEventListener('load', __runDeferred, { once: true });\n")
                        sb.append("      if (document.readyState === 'loading') {\n")
                        sb.append("        document.addEventListener('DOMContentLoaded', function(){ setTimeout(__runDeferred, 450); }, { once: true });\n")
                        sb.append("      } else {\n")
                        sb.append("        setTimeout(__runDeferred, 250);\n")
                        sb.append("      }\n")
                        sb.append("    }\n")
                    }
                }
                sb.append("  })();\n")
            }
            sb.append("})();\n")
        }
        sb.append("})();\n")
        return sb.toString()
    }

    private fun buildExtensionRuntimeShimJs(ext: InstalledExtension, isBackground: Boolean): String {
        val manifestObj = runCatching { JSONObject(ext.manifestJson) }.getOrNull()
            ?: JSONObject().apply {
                put("manifest_version", 3)
                put("name", ext.name)
                put("version", ext.version)
                put("description", ext.description)
            }
        val i18nMap = loadI18nMessages(ext)
        val sb = StringBuilder()
        sb.append("(function(){\n")
        sb.append(ExtensionJsShims.buildFetchAndWorkerFallbackJs(isBackground, ext.id)).append("\n")
        sb.append(ExtensionJsShims.buildSharedShimFactoryJs()).append("\n")
        sb.append("var __c = window.__atBuildChromeShim(")
        sb.append(JSONObject.quote(ext.id)).append(", ")
        sb.append(sanitizeJsLineSeparators(manifestObj.toString())).append(", ")
        sb.append(sanitizeJsLineSeparators(i18nMap.toString())).append(", ")
        sb.append(if (isBackground) "true" else "false")
        sb.append(");\n")
        if (isBackground) {
            sb.append(
                """
          self.clients = self.clients || {
            matchAll: function(){ return Promise.resolve([]); },
            claim: function(){ return Promise.resolve(); }
          };
          self.skipWaiting = self.skipWaiting || function(){ return Promise.resolve(); };
          if (typeof window.importScripts !== 'function') {
            window.importScripts = function() {
              for (var i = 0; i < arguments.length; i++) {
                var p = String(arguments[i] || '').replace(/^\/+/, '');
                var u = p.indexOf('://') >= 0 ? p : ('https://$VIRTUAL_ASSET_HOST/' + ${JSONObject.quote(ext.id)} + '/' + p);
                var xhr = new XMLHttpRequest();
                xhr.open('GET', u, false);
                xhr.send(null);
                if (xhr.status >= 200 && xhr.status < 400 && xhr.responseText) {
                  (0, eval)(xhr.responseText);
                }
              }
            };
          }
                """.trimIndent()
            ).append("\n")
        }
        sb.append("if (!window.chrome || typeof window.chrome !== 'object') window.chrome = {};\n")
        sb.append("try { Object.assign(window.chrome, __c); } catch(_) { window.chrome = __c; }\n")
        sb.append("if (!window.browser || typeof window.browser !== 'object') window.browser = {};\n")
        sb.append("try { Object.assign(window.browser, __c); } catch(_) { window.browser = __c; }\n")
        sb.append("})();\n")
        return sb.toString()
    }

    private fun loadI18nMessages(ext: InstalledExtension): JSONObject {
        val out = JSONObject()
        val locale = runCatching { JSONObject(ext.manifestJson).optString("default_locale") }
            .getOrDefault("")
            .ifBlank { "en" }
        val candidates = listOf("_locales/$locale/messages.json", "_locales/en/messages.json")
        for (rel in candidates) {
            val txt = readTextAsset(ext.id, rel) ?: continue
            val parsed = runCatching { JSONObject(txt) }.getOrNull() ?: continue
            val keys = parsed.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val msg = parsed.optJSONObject(k)?.optString("message") ?: ""
                if (msg.isNotEmpty()) {
                    out.put(k, msg)
                }
            }
            if (out.length() > 0) break
        }
        return out
    }

    private fun unzipSafely(rawBytes: ByteArray, zipOffset: Int, targetDir: File) {
        val canonicalTarget = targetDir.canonicalPath + File.separator
        ZipInputStream(ByteArrayInputStream(rawBytes, zipOffset, rawBytes.size - zipOffset)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val rel = entry.name.replace('\\', '/').trimStart('/')
                if (rel.isNotEmpty()) {
                    val outFile = File(targetDir, rel)
                    val canonicalOut = outFile.canonicalPath
                    check(canonicalOut.startsWith(canonicalTarget) || canonicalOut == targetDir.canonicalPath) {
                        "Unsafe path inside extension archive: $rel"
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            zis.copyTo(fos)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun copyDirectoryContents(srcDir: File, destDir: File) {
        val canonicalSrc = srcDir.canonicalPath + File.separator
        for (file in srcDir.walkTopDown()) {
            if (file == srcDir) continue
            val rel = file.canonicalPath.removePrefix(canonicalSrc)
            val dest = File(destDir, rel)
            if (file.isDirectory) {
                dest.mkdirs()
            } else {
                dest.parentFile?.mkdirs()
                FileInputStream(file).use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }

    private fun deriveExtensionId(manifest: JSONObject, name: String): String {
        val keySeed = manifest.optString("key").ifBlank { name.trim().lowercase(Locale.US) }
        val digest = MessageDigest.getInstance("SHA-256").digest(keySeed.toByteArray(Charsets.UTF_8))
        val hex = digest.take(6).joinToString("") { "%02x".format(it) }
        val slug = Regex("[^a-z0-9]+").replace(name.lowercase(Locale.US), "_")
            .trim('_')
            .take(14)
            .ifBlank { "ext" }
        return "${slug}_$hex"
    }

    private fun findManifestFile(dir: File): File? {
        val direct = File(dir, "manifest.json")
        if (direct.exists()) return direct
        return dir.walkTopDown().maxDepth(3).firstOrNull { it.isFile && it.name == "manifest.json" }
    }

    private fun cleanRelativePath(raw: String): String {
        return raw.trim().replace('\\', '/').trimStart('/').removePrefix("./")
    }

    private fun sanitizeJsLineSeparators(js: String): String {
        return js.removePrefix("\ufeff")
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
    }

    private fun computeDirStats(dir: File): Pair<Int, Long> {
        if (!dir.exists()) return 0 to 0L
        var count = 0
        var bytes = 0L
        for (file in dir.walkTopDown().filter { it.isFile && it.name != "storage_local.json" }) {
            count++
            bytes += file.length()
        }
        return count to bytes
    }

    private fun guessMimeType(path: String): String {
        val clean = path.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return when {
            clean.endsWith(".js") || clean.endsWith(".mjs") -> "application/javascript"
            clean.endsWith(".css") -> "text/css"
            clean.endsWith(".html") || clean.endsWith(".htm") -> "text/html"
            clean.endsWith(".json") -> "application/json"
            clean.endsWith(".wasm") -> "application/wasm"
            clean.endsWith(".onnx") || clean.endsWith(".ort") || clean.endsWith(".tflite") -> "application/octet-stream"
            clean.endsWith(".png") -> "image/png"
            clean.endsWith(".jpg") || clean.endsWith(".jpeg") -> "image/jpeg"
            clean.endsWith(".svg") -> "image/svg+xml"
            clean.endsWith(".woff2") -> "font/woff2"
            clean.endsWith(".woff") -> "font/woff"
            clean.endsWith(".ttf") -> "font/ttf"
            clean.endsWith(".gif") -> "image/gif"
            clean.endsWith(".webp") -> "image/webp"
            clean.endsWith(".txt") -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    private fun jsonToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i)
            if (!s.isNullOrBlank()) out.add(s)
        }
        return out
    }

    private fun parseRules(arr: JSONArray?): List<ContentScriptRule> {
        if (arr == null) return emptyList()
        val out = mutableListOf<ContentScriptRule>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                ContentScriptRule(
                    matches = jsonToList(obj.optJSONArray("matches")),
                    excludeMatches = jsonToList(obj.optJSONArray("excludeMatches")),
                    jsFiles = jsonToList(obj.optJSONArray("jsFiles")),
                    cssFiles = jsonToList(obj.optJSONArray("cssFiles")),
                    runAt = obj.optString("runAt", "document_idle"),
                    allFrames = obj.optBoolean("allFrames", false),
                    matchAboutBlank = obj.optBoolean("matchAboutBlank", false),
                    includeGlobs = jsonToList(obj.optJSONArray("includeGlobs")),
                    excludeGlobs = jsonToList(obj.optJSONArray("excludeGlobs"))
                )
            )
        }
        return out
    }

    private fun parseDnrRulesFromManifest(rootDir: File, manifest: JSONObject): List<DnrQueryRedirectRule> {
        val dnrObj = manifest.optJSONObject("declarative_net_request") ?: return emptyList()
        val resources = dnrObj.optJSONArray("rule_resources") ?: return emptyList()
        val out = mutableListOf<DnrQueryRedirectRule>()
        val canonicalRoot = rootDir.canonicalPath + File.separator

        for (i in 0 until resources.length()) {
            val resObj = resources.optJSONObject(i) ?: continue
            if (!resObj.optBoolean("enabled", true)) continue
            val relPath = cleanRelativePath(resObj.optString("path"))
            if (relPath.isBlank()) continue
            val rulesFile = File(rootDir, relPath)
            if (!rulesFile.exists() || !rulesFile.isFile) continue
            if (!rulesFile.canonicalPath.startsWith(canonicalRoot)) continue

            val rulesArr = runCatching { JSONArray(rulesFile.readText(Charsets.UTF_8)) }.getOrNull() ?: continue
            for (j in 0 until rulesArr.length()) {
                val rule = rulesArr.optJSONObject(j) ?: continue
                val action = rule.optJSONObject("action") ?: continue
                if (!action.optString("type").equals("redirect", ignoreCase = true)) continue
                val paramsArr = action.optJSONObject("redirect")
                    ?.optJSONObject("transform")
                    ?.optJSONObject("queryTransform")
                    ?.optJSONArray("addOrReplaceParams")
                    ?: continue
                val qParams = linkedMapOf<String, String>()
                for (k in 0 until paramsArr.length()) {
                    val pObj = paramsArr.optJSONObject(k) ?: continue
                    val pKey = pObj.optString("key")
                    val pVal = pObj.optString("value")
                    if (!pKey.isNullOrBlank()) qParams[pKey] = pVal
                }
                if (qParams.isEmpty()) continue
                val cond = rule.optJSONObject("condition") ?: continue
                val regexFilter = cond.optString("regexFilter").ifBlank {
                    val urlFilter = cond.optString("urlFilter")
                    if (!urlFilter.isNullOrBlank()) convertDnrUrlFilterToRegex(urlFilter) else ""
                }
                if (regexFilter.isBlank()) continue
                val resourceTypes = jsonToList(cond.optJSONArray("resourceTypes"))
                out.add(DnrQueryRedirectRule(regexFilter, resourceTypes, qParams))
            }
        }
        return out
    }

    private fun parseDnrRules(arr: JSONArray?): List<DnrQueryRedirectRule> {
        if (arr == null) return emptyList()
        val out = mutableListOf<DnrQueryRedirectRule>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val regexFilter = obj.optString("regexFilter")
            if (regexFilter.isNullOrBlank()) continue
            val resourceTypes = jsonToList(obj.optJSONArray("resourceTypes"))
            val qpObj = obj.optJSONObject("queryParams")
            val qParams = linkedMapOf<String, String>()
            if (qpObj != null) {
                val keys = qpObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    qParams[k] = qpObj.optString(k)
                }
            }
            if (qParams.isNotEmpty()) {
                out.add(DnrQueryRedirectRule(regexFilter, resourceTypes, qParams))
            }
        }
        return out
    }

    private fun convertDnrUrlFilterToRegex(rawFilter: String): String {
        var f = rawFilter.trim()
        val anchorStartHost = f.startsWith("||")
        val anchorStart = !anchorStartHost && f.startsWith("|")
        val anchorEnd = f.endsWith("|")
        if (anchorStartHost) {
            f = f.removePrefix("||")
        } else if (anchorStart) {
            f = f.removePrefix("|")
        }
        if (anchorEnd && f.isNotEmpty()) {
            f = f.dropLast(1)
        }
        val body = buildString {
            for (c in f) {
                when (c) {
                    '*' -> append(".*")
                    '^' -> append("(?:[^a-zA-Z0-9_.%-]|$)")
                    else -> append(Regex.escape(c.toString()))
                }
            }
        }
        val prefix = when {
            anchorStartHost -> "^https?://(?:[^/]+\\.)?"
            anchorStart -> "^"
            else -> ""
        }
        val suffix = if (anchorEnd) "$" else ""
        return "$prefix$body$suffix"
    }
}

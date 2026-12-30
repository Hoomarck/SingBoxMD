package io.github.hoomarck.singboxmd.ui

import android.app.Application
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import android.service.quicksettings.TileService
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.coreconfig.SyncState
import io.github.hoomarck.singboxmd.coreconfig.parseJsonObject
import io.github.hoomarck.singboxmd.coresync.AndroidSettings
import io.github.hoomarck.singboxmd.coresync.AndroidSettingsStore
import io.github.hoomarck.singboxmd.coresync.AppSettingsAstStore
import io.github.hoomarck.singboxmd.coresync.AutoBackupStatus
import io.github.hoomarck.singboxmd.coresync.BackupRestoreManager
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode
import io.github.hoomarck.singboxmd.coresync.ProfileManager
import io.github.hoomarck.singboxmd.coresync.RuleSetAcquireResult
import io.github.hoomarck.singboxmd.coresync.RuleSetFileInfo
import io.github.hoomarck.singboxmd.coresync.RuleSetManager
import io.github.hoomarck.singboxmd.coresync.RuleSetOutcome
import io.github.hoomarck.singboxmd.coresync.RuleSetStatus
import java.time.Instant
import java.time.OffsetDateTime
import io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset
import io.github.hoomarck.singboxmd.coresync.TunStackMode
import io.github.hoomarck.singboxmd.coresync.WebDavEndpoint
import io.github.hoomarck.singboxmd.ipc.CoreConnectionState
import io.github.hoomarck.singboxmd.ipc.CoreProcessMarker
import io.github.hoomarck.singboxmd.ipc.LibboxClient
import io.github.hoomarck.singboxmd.ipc.normalizeClashMode
import io.github.hoomarck.singboxmd.ipc.persistedClashMode
import io.github.hoomarck.singboxmd.net.AppUpdateCheckResult
import io.github.hoomarck.singboxmd.net.AppUpdateChecker
import io.github.hoomarck.singboxmd.net.AppUpdateInfo
import io.github.hoomarck.singboxmd.net.ChannelIpResult
import io.github.hoomarck.singboxmd.net.ConnectivityCheckService
import io.github.hoomarck.singboxmd.net.ConnectivityChecker
import io.github.hoomarck.singboxmd.net.ConnectivityParser
import io.github.hoomarck.singboxmd.net.ConnectivityResult
import io.github.hoomarck.singboxmd.net.ProxyProbeStatus
import io.github.hoomarck.singboxmd.tile.SingboxMdTileService
import io.github.hoomarck.singboxmd.ui.theme.ThemePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

private const val FALLBACK_APP_VERSION = "1.0.0"
private const val TEST_GROUP_TIMEOUT_MS = 4_000L
private const val DUE_PROFILE_UPDATE_INTERVAL_MS = 5 * 60 * 1000L

/**
 * Activity-scoped coordinator between Compose and the persistent Phase 2-4
 * layers. All blocking file/network/native work runs on Dispatchers.IO. The
 * service process never references this class or anything under ui/.
 */
class AppController internal constructor(
    private val appContext: Context?,
    private val coreDirectory: Path,
    private val astStore: AppSettingsAstStore = AppSettingsAstStore(coreDirectory),
    private val androidStore: AndroidSettingsStore = AndroidSettingsStore(coreDirectory),
    private val marker: CoreProcessMarker = appContext?.let { CoreProcessMarker.forContext(it) } ?: CoreProcessMarker(coreDirectory),
    val client: LibboxClient,
    private val runBackgroundInit: Boolean = true,
    private val connectivityChecker: ConnectivityChecker = ConnectivityCheckService(coreDirectory),
    private val connectivityAutoDelayMs: Long = CONNECTIVITY_AUTO_DELAY_MS,
    private val updateChecker: AppUpdateChecker = AppUpdateChecker(),
    val appVersion: String = FALLBACK_APP_VERSION,
    private val testGroupTimeoutMs: Long = TEST_GROUP_TIMEOUT_MS,
    private val injectedHttpClient: OkHttpClient? = null,
    private val installedAppsProvider: (() -> List<InstalledApp>)? = null,
) : AutoCloseable {
    /** Android-facing constructor used by MainActivity. */
    constructor(application: Application) : this(
        appContext = application.applicationContext,
        coreDirectory = application.applicationContext.filesDir.toPath(),
        client = LibboxClient(application.applicationContext),
        marker = CoreProcessMarker.forContext(application.applicationContext),
        appVersion = installedAppVersion(application),
    )

    // One shared OkHttpClient backs every sync/WebDAV manager this controller
    // creates, so repeated profile/rule/backup actions reuse one dispatcher and
    // connection pool instead of leaking a new client per call. Internally built
    // clients are released in close(); an injected client stays caller-owned.
    private val sharedHttpClientDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        injectedHttpClient ?: OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }
    private val sharedHttpClient: OkHttpClient get() = sharedHttpClientDelegate.value
    private val ownsHttpClient: Boolean get() = injectedHttpClient == null

    /** Test/diagnostic hook: whether this controller had to build its own HTTP client. */
    internal val isSharedHttpClientInitialized: Boolean
        get() = sharedHttpClientDelegate.isInitialized()

    /** Test hook: the materialized shared client, or null when it was never needed. */
    internal fun sharedHttpClientForTest(): OkHttpClient? =
        if (sharedHttpClientDelegate.isInitialized()) sharedHttpClientDelegate.value else null

    private fun newProfileManager(): ProfileManager =
        ProfileManager(coreDirectory, client = sharedHttpClient)

    /** First profile added to an empty store becomes active instead of leaving no selection. */
    private fun ensureProfileActive(manager: ProfileManager, item: ProfileItem) {
        if (manager.activeProfileId.isEmpty() && manager.profiles.isNotEmpty()) {
            manager.setActive(item)
        }
    }

    /** Rule sets use their own short-timeout client (not the 60s sync/WebDAV client). */
    private fun newRuleSetManager(defaultBaseUrl: String = RuleSetManager.DEFAULT_BASE_URL): RuleSetManager =
        RuleSetManager(coreDirectory, defaultBaseUrl = defaultBaseUrl)

    private fun newBackupManager(): BackupRestoreManager =
        BackupRestoreManager(coreDirectory, client = sharedHttpClient)

    private val context: Context
        get() = checkNotNull(appContext) { "Android context is unavailable for this controller instance" }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val coreDirectoryPath: Path get() = coreDirectory

    private val profileMutex = Mutex()
    private val settingsMutex = Mutex()
    private val ruleMutex = Mutex()
    private val backupMutex = Mutex()
    private val lifecycleLock = Any()
    @Volatile
    private var foreground: Boolean = false

    private val _shared = MutableStateFlow(
        runCatching { parseSharedUiSettings(astStore.readSharedSettings()) }
            .getOrDefault(SharedUiSettings()),
    )
    val shared = _shared.asStateFlow()

    private val _android = MutableStateFlow(
        runCatching { androidStore.load(persistDefault = false) }.getOrDefault(AndroidSettings()),
    )
    val android = _android.asStateFlow()

    private val _profiles = MutableStateFlow<List<ProfileItem>>(emptyList())
    val profiles = _profiles.asStateFlow()

    private val _activeProfileId = MutableStateFlow("")
    val activeProfileId = _activeProfileId.asStateFlow()

    private val _profileBusy = MutableStateFlow(false)
    val profileBusy = _profileBusy.asStateFlow()

    private val _updatingProfileId = MutableStateFlow<String?>(null)
    val updatingProfileId = _updatingProfileId.asStateFlow()

    private val _rules = MutableStateFlow<List<RuleSetFileInfo>>(emptyList())
    val ruleSets = _rules.asStateFlow()

    private val _pendingRuleCount = MutableStateFlow(0)
    val pendingRuleCount = _pendingRuleCount.asStateFlow()

    private val _ruleBusy = MutableStateFlow(false)
    val ruleBusy = _ruleBusy.asStateFlow()

    private val _ruleProgress = MutableStateFlow<RuleProgressUi?>(null)
    val ruleProgress = _ruleProgress.asStateFlow()

    @Volatile
    private var activeRuleManager: RuleSetManager? = null
    private var ruleActionJob: Job? = null
    private val ruleJobLock = Any()

    private val lastDueRuleSetUpdateAtMs = AtomicLong(0L)

    private val _syncState = MutableStateFlow<SyncState?>(null)
    val syncState = _syncState.asStateFlow()

    private val _backupBusy = MutableStateFlow(false)
    val backupBusy = _backupBusy.asStateFlow()

    private val _backupConflict = MutableStateFlow<BackupConflictUi?>(null)
    val backupConflict = _backupConflict.asStateFlow()

    private val _reloadNeeded = MutableStateFlow(false)
    val reloadNeeded = _reloadNeeded.asStateFlow()

    private val _outboundOrder = MutableStateFlow<List<String>>(emptyList())
    val outboundOrder = _outboundOrder.asStateFlow()

    private val _testingGroups = MutableStateFlow<Set<String>>(emptySet())
    val testingGroups = _testingGroups.asStateFlow()
    private val groupTestJobs = ConcurrentHashMap<String, Job>()

    private val _installedApps = MutableStateFlow<List<InstalledApp>>(emptyList())
    val installedApps = _installedApps.asStateFlow()

    private val _appsLoading = MutableStateFlow(false)
    val appsLoading = _appsLoading.asStateFlow()

    private val _appsLoadFailed = MutableStateFlow(false)
    val appsLoadFailed = _appsLoadFailed.asStateFlow()

    private val _nativeVersion = MutableStateFlow("")
    val nativeVersion = _nativeVersion.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    val availableUpdate = _availableUpdate.asStateFlow()

    private val _updateDialog = MutableStateFlow<AppUpdateInfo?>(null)
    val updateDialog = _updateDialog.asStateFlow()

    private val _updateChecking = MutableStateFlow(false)
    val updateChecking = _updateChecking.asStateFlow()

    private val autoUpdateCheckStarted = AtomicBoolean(false)
    private val lastDueProfileUpdateAtMs = AtomicLong(0L)
    @Volatile
    private var ignoredUpdateVersion: String? = null

    private val _notices = MutableSharedFlow<UiNotice>(extraBufferCapacity = 32)
    val notices = _notices.asSharedFlow()

    private val _coreRequested = MutableStateFlow(false)
    @Volatile
    private var stopRequested: Boolean = false
    @Volatile
    private var coreStartRequestedAtNanos: Long? = null
    private var consecutiveMarkerMisses: Int = 0
    private val _markerRunning = MutableStateFlow(runCatching { marker.isRunning() }.getOrDefault(false))
    private val _running = MutableStateFlow(runCatching { marker.isRunning() }.getOrDefault(false))
    val running = _running.asStateFlow()

    private val _connectivityResult = MutableStateFlow<ConnectivityResult?>(null)
    val connectivityResult = _connectivityResult.asStateFlow()

    private val _connectivityChecking = MutableStateFlow(false)
    val connectivityChecking = _connectivityChecking.asStateFlow()

    private val _connectivityIpMasked = MutableStateFlow(true)
    val connectivityIpMasked = _connectivityIpMasked.asStateFlow()

    private val connectivityLock = Any()
    private var connectivityJob: Job? = null
    private var connectivityAutoJob: Job? = null
    private var connectivityGeneration: Long = 0L

    init {
        if (runBackgroundInit) {
            // Observe the command channel to clear optimistic start state, and keep
            // the service marker warm so notification-initiated starts are noticed.
            scope.launch {
                client.connection.collectLatest { state ->
                    val marked = runCatching { marker.isRunning() }.getOrDefault(false)
                    val protecting = isCoreStartProtecting()
                    if (state == CoreConnectionState.CONNECTED) {
                        consecutiveMarkerMisses = 0
                        if (marked) {
                            coreStartRequestedAtNanos = null
                            _markerRunning.value = true
                        }
                        if (marked || !protecting) {
                            _coreRequested.value = false
                        }
                        loadRuntimeOrder()
                    }
                    if (state == CoreConnectionState.DISCONNECTED && !marked && hasActiveVpnState()) {
                        val startProtectionActive = protecting && !stopRequested &&
                            runCatching { marker.readFailure() }.getOrNull().isNullOrBlank()
                        if (!startProtectionActive) abandonVpnSession()
                    } else {
                        recomputeRunning()
                    }
                }
            }
            scope.launch {
                while (isActive) {
                    if (foreground) pollVpnStateOnce()
                    delay(1_000L)
                }
            }
            // Auto-check once after the VPN transitions to CONNECTED while the
            // UI is foreground. No periodic background probing is scheduled.
            scope.launch {
                var wasConnected = false
                client.connection.collectLatest { state ->
                    val connected = state == CoreConnectionState.CONNECTED
                    if (connected && !wasConnected && foreground) {
                        scheduleConnectivityCheckAfterConnect()
                    }
                    wasConnected = connected
                }
            }
            refreshProfiles()
            refreshSyncState()
            maybeAutoUpdateDueProfiles()
            maybeAutoUpdateRuleSets()
            maybeAutoCheckAppUpdate()
        }
    }

    // ------------------------------------------------------------------
    // Notifications / lifecycle / core state
    // ------------------------------------------------------------------

    private fun emit(notice: UiNotice) {
        _notices.tryEmit(notice)
    }

    fun notify(messageRes: Int, detail: String? = null) {
        emit(UiNotice(messageRes, detail = detail))
    }

    @Synchronized
    private fun recomputeRunning() {
        val state = client.connection.value
        _running.value = (!stopRequested && _markerRunning.value) ||
            state == CoreConnectionState.CONNECTED ||
            (_coreRequested.value && state != CoreConnectionState.DISCONNECTED)
    }

    private fun hasActiveVpnState(): Boolean =
        _markerRunning.value ||
            _running.value ||
            _coreRequested.value ||
            client.connection.value != CoreConnectionState.DISCONNECTED

    /**
     * One instance of the foreground 1-second liveness loop. It only performs
     * the read-only marker.isRunning() check. Never probe VPN consent here:
     * on Android that check is not read-only and can revoke another VPN app.
     */
    internal fun pollVpnStateOnce() {
        if (!foreground) return
        val marked = runCatching { marker.isRunning() }.getOrDefault(false)
        if (stopRequested) {
            // A STOP intent is queued behind the service's native worker.
            // Ignore the old marker until the service really clears it.
            if (!marked) {
                stopRequested = false
                _markerRunning.value = false
                recomputeRunning()
            }
            return
        }
        if (marked) consecutiveMarkerMisses = 0 else consecutiveMarkerMisses++
        val explicitClear = marker.isExplicitlyCleared()
        val ipcConnected = client.connection.value == CoreConnectionState.CONNECTED
        val confirmedMiss = explicitClear || (!ipcConnected && consecutiveMarkerMisses >= 2)
        if (marked != _markerRunning.value) {
            val wasRunning = _markerRunning.value
            if (wasRunning && !marked) {
                // Explicit marker removal means STOP/onRevoke; an existing
                // marker with a transient probe failure only counts once IPC
                // is also down for two consecutive ticks.
                if (confirmedMiss) abandonVpnSession() else recomputeRunning()
            } else {
                _markerRunning.value = marked
                recomputeRunning()
            }
        } else {
            recomputeRunning()
        }
    }

    @Synchronized
    private fun abandonVpnSession() {
        coreStartRequestedAtNanos = null
        cancelConnectivityCheck(resetProxy = true)
        client.disconnect()
        _coreRequested.value = false
        _markerRunning.value = false
        _reloadNeeded.value = false
        recomputeRunning()
    }

    /** Call from Activity.onStart. Only opens IPC when the service is actually active. */
    fun onForeground() {
        synchronized(lifecycleLock) {
            foreground = true
            // Detect a revoke that happened while backgrounded before opening IPC.
            val marked = runCatching { marker.isRunning() }.getOrDefault(false)
            if (marked) consecutiveMarkerMisses = 0 else consecutiveMarkerMisses++
            val explicitClear = marker.isExplicitlyCleared()
            val ipcConnected = client.connection.value == CoreConnectionState.CONNECTED
            if (!marked && hasActiveVpnState() && (explicitClear || (!ipcConnected && consecutiveMarkerMisses >= 2))) {
                abandonVpnSession()
            } else if (!stopRequested) {
                if (marked || !hasActiveVpnState()) _markerRunning.value = marked
                recomputeRunning()
            }
        }
        scope.launch {
            reloadSettingsFromDisk()
            maybeAutoCheckAppUpdate()
            synchronized(lifecycleLock) {
                if (!foreground) return@synchronized
                val marked = runCatching { marker.isRunning() }.getOrDefault(false)
                if (marked) consecutiveMarkerMisses = 0 else consecutiveMarkerMisses++
                val explicitClear = marker.isExplicitlyCleared()
                val ipcConnected = client.connection.value == CoreConnectionState.CONNECTED
                if (!marked && hasActiveVpnState() && (explicitClear || (!ipcConnected && consecutiveMarkerMisses >= 2))) {
                    abandonVpnSession()
                    return@synchronized
                }
                if (stopRequested) {
                    if (!marked) {
                        stopRequested = false
                        _markerRunning.value = false
                    }
                } else if (marked || !hasActiveVpnState()) {
                    _markerRunning.value = marked
                }
                if ((!stopRequested && marked) || _coreRequested.value) client.connect()
                recomputeRunning()
            }
        }
        refreshProfiles()
        refreshRuleSets()
        refreshSyncState()
        maybeAutoUpdateDueProfiles()
        maybeAutoUpdateRuleSets()
    }

    /** Call from Activity.onStop. The VPN keeps running in :bg; only the UI IPC closes. */
    fun onBackground() {
        cancelConnectivityCheck(resetProxy = false)
        synchronized(lifecycleLock) {
            foreground = false
            client.disconnect()
        }
    }

    /**
     * Called only after Android VPN consent and notification permission flow.
     * Returns false if the runtime still reports that consent is missing.
     */
    private fun isCoreStartProtecting(): Boolean {
        if (stopRequested) return false
        val requestedAt = coreStartRequestedAtNanos ?: return false
        val elapsed = System.nanoTime() - requestedAt
        if (elapsed !in 0..CORE_START_PROTECTION_WINDOW_NANOS) {
            coreStartRequestedAtNanos = null
            return false
        }
        return true
    }

    fun startCore(): Boolean {
        stopRequested = false
        coreStartRequestedAtNanos = System.nanoTime()
        _coreRequested.value = true
        recomputeRunning()
        // A new explicit start must not inherit an old :bg failure.
        runCatching { marker.clearFailure() }
        val started = client.startCore()
        if (!started) {
            coreStartRequestedAtNanos = null
            _coreRequested.value = false
            recomputeRunning()
            if (client.lastError.value == LibboxClient.VPN_PERMISSION_REQUIRED) {
                emit(UiNotice(R.string.notice_vpn_denied))
            } else {
                emit(UiNotice(R.string.notice_core_start_failed, detail = client.lastError.value))
            }
            return false
        }
        scope.launch {
            repeat(32) {
                delay(500L)
                if (stopRequested) return@launch
                if (!stopRequested && runCatching { marker.isRunning() }.getOrDefault(false)) {
                    coreStartRequestedAtNanos = null
                    _markerRunning.value = true
                    recomputeRunning()
                    if (client.connection.value == CoreConnectionState.DISCONNECTED) {
                        client.connect()
                    }
                    loadRuntimeOrder()
                    return@launch
                }
                val failure = runCatching { marker.readFailure() }.getOrNull()
                if (!failure.isNullOrBlank()) {
                    coreStartRequestedAtNanos = null
                    _coreRequested.value = false
                    if (!runCatching { marker.isRunning() }.getOrDefault(false)) _markerRunning.value = false
                    recomputeRunning()
                    client.disconnect()
                    client.reportExternalError(failure)
                    emit(UiNotice(R.string.notice_core_start_failed, detail = failure))
                    return@launch
                }
            }
            coreStartRequestedAtNanos = null
            if (client.connection.value != CoreConnectionState.CONNECTED) {
                _coreRequested.value = false
                if (!runCatching { marker.isRunning() }.getOrDefault(false)) _markerRunning.value = false
                recomputeRunning()
                emit(UiNotice(R.string.notice_core_start_timeout, detail = client.lastError.value))
            }
        }
        return true
    }

    fun stopCore() {
        coreStartRequestedAtNanos = null
        cancelConnectivityCheck(resetProxy = true)
        _coreRequested.value = false
        stopRequested = true
        _reloadNeeded.value = false
        client.stopCore()
        recomputeRunning()
        emit(UiNotice(R.string.notice_core_stop_requested))
    }

    fun reloadCore() {
        if (!_running.value) {
            emit(UiNotice(R.string.notice_core_not_running))
            return
        }
        client.reloadCore()
        _reloadNeeded.value = false
        scope.launch {
            delay(800L)
            loadRuntimeOrder()
        }
        emit(UiNotice(R.string.notice_reload_requested))
    }

    // ------------------------------------------------------------------
    // Connectivity & exit IP (one-shot, foreground-only)
    // ------------------------------------------------------------------

    /** Manual refresh; ignores taps while a check is already in flight. */
    fun checkConnectivity() {
        synchronized(connectivityLock) {
            if (_connectivityChecking.value) return
            connectivityAutoJob?.cancel()
            connectivityAutoJob = null
            startConnectivityCheckLocked()
        }
    }

    fun toggleConnectivityIpMasked() {
        _connectivityIpMasked.value = !_connectivityIpMasked.value
    }

    fun setConnectivityIpMasked(masked: Boolean) {
        _connectivityIpMasked.value = masked
    }

    /**
     * One-tap repair for LOCAL_PROXY_DISABLED: persist localProxyEnabled=true,
     * hot-reload the running core so it injects the mixed inbound, then run one
     * fresh check after the rewritten config exposes the local port.
     */
    fun enableLocalProxyAndReload() {
        _android.value = _android.value.copy(localProxyEnabled = true)
        persistAndroid(requiresReload = false) {
            if (_running.value) {
                _reloadNeeded.value = false
                client.reloadCore()
            }
            emit(UiNotice(R.string.notice_local_proxy_enabled_reloading))
            scope.launch {
                delay(600L)
                val deadline = System.nanoTime() + 3_000_000_000L
                while (System.nanoTime() < deadline) {
                    if (!foreground || !_running.value) return@launch
                    val config = coreDirectory.resolve("running_config.json")
                    val port = runCatching {
                        if (!Files.isRegularFile(config)) null
                        else ConnectivityParser.findLocalProxyPort(
                            String(Files.readAllBytes(config), StandardCharsets.UTF_8),
                        )
                    }.getOrNull()
                    if (port != null) break
                    delay(150L)
                }
                delay(250L)
                if (foreground && _running.value && runCatching { marker.isRunning() }.getOrDefault(false)) {
                    checkConnectivity()
                }
            }
        }
    }

    private fun scheduleConnectivityCheckAfterConnect() {
        synchronized(connectivityLock) {
            connectivityAutoJob?.cancel()
            connectivityAutoJob = scope.launch {
                delay(connectivityAutoDelayMs)
                if (!foreground) return@launch
                if (!runCatching { marker.isRunning() }.getOrDefault(false)) return@launch
                if (client.connection.value != CoreConnectionState.CONNECTED) return@launch
                startConnectivityCheck()
            }
        }
    }

    private fun startConnectivityCheck() {
        synchronized(connectivityLock) {
            if (_connectivityChecking.value) return
            connectivityAutoJob = null
            startConnectivityCheckLocked()
        }
    }

    private fun startConnectivityCheckLocked() {
        connectivityJob?.cancel()
        val generation = ++connectivityGeneration
        _connectivityChecking.value = true
        connectivityJob = scope.launch {
            var result: ConnectivityResult? = null
            var failure: Throwable? = null
            try {
                val coreRunning = runCatching { marker.isRunning() }.getOrDefault(false)
                result = connectivityChecker.check(coreRunning)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                failure = error
            } finally {
                val applied = synchronized(connectivityLock) {
                    if (generation != connectivityGeneration) {
                        false
                    } else {
                        if (result != null) _connectivityResult.value = result
                        _connectivityChecking.value = false
                        connectivityJob = null
                        true
                    }
                }
                if (applied && failure != null) {
                    emit(UiNotice(R.string.notice_connectivity_check_failed, detail = failure?.message))
                }
            }
        }
    }

    private fun cancelConnectivityCheck(resetProxy: Boolean) {
        synchronized(connectivityLock) {
            connectivityGeneration++
            connectivityAutoJob?.cancel()
            connectivityAutoJob = null
            connectivityJob?.cancel()
            connectivityJob = null
            _connectivityChecking.value = false
            if (resetProxy) {
                val current = _connectivityResult.value ?: return@synchronized
                _connectivityResult.value = current.copy(
                    proxy = ChannelIpResult.EMPTY,
                    googleMs = -1L,
                    githubMs = -1L,
                    cloudflareMs = -1L,
                    proxyStatus = ProxyProbeStatus.CORE_STOPPED,
                )
            }
        }
    }

    private fun loadRuntimeOrder() {
        try {
            val file = coreDirectory.resolve("running_config.json")
            if (!Files.isRegularFile(file)) return
            val root = parseJsonObject(
                Files.readAllBytes(file).toString(StandardCharsets.UTF_8),
                "running_config.json",
            )
            val outbounds = root["outbounds"] as? JsonArray ?: return
            _outboundOrder.value = outbounds.mapNotNull { item ->
                ((item as? JsonObject)?.get("tag") as? JsonPrimitive)?.takeIf { it.isString }?.content
            }
        } catch (_: Exception) {
            // Panel ordering remains valid even if this advisory order cannot be read.
        }
    }

    private fun reloadSettingsFromDisk() {
        runCatching { parseSharedUiSettings(astStore.readSharedSettings()) }.onSuccess { _shared.value = it }
        runCatching { androidStore.load(persistDefault = false) }.onSuccess { _android.value = it }
    }

    private fun loadNativeVersion() {
        scope.launch {
            val version = runCatching { client.nativeVersion() }.getOrNull()
            _nativeVersion.value = version?.takeIf { it.isNotBlank() } ?: "!"
        }
    }

    // ------------------------------------------------------------------
    // Shared settings (AST-safe patches) and Android settings
    // ------------------------------------------------------------------

    private fun persistSharedPatchLocked(patch: Map<String, JsonPrimitive>): SharedUiSettings {
        val merged = astStore.patchSharedSettings(JsonObject(patch))
        val parsed = parseSharedUiSettings(merged)
        _shared.value = parsed
        return parsed
    }

    private fun launchSharedPatch(
        patch: Map<String, JsonPrimitive>,
        requiresReload: Boolean = false,
        afterSave: ((SharedUiSettings) -> Unit)? = null,
    ) {
        scope.launch {
            settingsMutex.withLock {
                try {
                    val updated = persistSharedPatchLocked(patch)
                    if (requiresReload && _running.value) _reloadNeeded.value = true
                    afterSave?.invoke(updated)
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_settings_save_failed, detail = error.message))
                }
            }
        }
    }

    fun setLanguage(mode: String) {
        val normalized = AppLocales.normalize(mode)
        launchSharedPatch(
            mapOf("Language" to JsonPrimitive(normalized)),
            afterSave = {
                scope.launch {
                    withContext(Dispatchers.Main.immediate) {
                        runCatching { AppLocales.apply(normalized) }
                            .onFailure { emit(UiNotice(R.string.notice_settings_save_failed, detail = it.message)) }
                    }
                }
            },
        )
    }

    fun setAppTheme(mode: String) {
        val normalized = ThemePolicy.normalizeMode(mode)
        _android.value = _android.value.copy(themeMode = normalized)
        persistAndroid(requiresReload = false)
    }

    fun setEnableIpv6(enabled: Boolean) {
        _shared.value = _shared.value.copy(enableIpv6 = enabled)
        launchSharedPatch(mapOf("EnableIpv6" to JsonPrimitive(enabled)), requiresReload = true)
    }

    fun setAutoUpdateRuleSets(enabled: Boolean) {
        _shared.value = _shared.value.copy(autoUpdateRuleSets = enabled)
        if (enabled) {
            // Persist first so disk-based checks see the new value, then run the Wi-Fi gate.
            scope.launch {
                settingsMutex.withLock {
                    runCatching { persistSharedPatchLocked(mapOf("AutoUpdateRuleSets" to JsonPrimitive(true))) }
                }
                lastDueRuleSetUpdateAtMs.set(0L)
                maybeAutoUpdateRuleSets()
            }
        } else {
            launchSharedPatch(mapOf("AutoUpdateRuleSets" to JsonPrimitive(false)), requiresReload = false)
        }
    }

    fun setMixinEnabled(kind: MixinKind, enabled: Boolean) {
        _shared.value = when (kind) {
            MixinKind.PRE -> _shared.value.copy(enablePreMixin = enabled)
            MixinKind.POST -> _shared.value.copy(enablePostMixin = enabled)
        }
        launchSharedPatch(mapOf(kind.sharedKey to JsonPrimitive(enabled)), requiresReload = true)
        refreshRuleSets()
    }

    fun setDynamicColor(enabled: Boolean) {
        _android.value = _android.value.copy(dynamicColor = enabled)
        persistAndroid(requiresReload = false)
    }

    /** Persists the Android-local update preference without touching shared settings or the core. */
    fun setAutoCheckAppUpdate(enabled: Boolean) {
        _android.value = _android.value.copy(autoCheckAppUpdate = enabled)
        persistAndroid(requiresReload = false)
    }

    // ------------------------------------------------------------------
    // App updates (one-shot, main process only)
    // ------------------------------------------------------------------

    /** Manual check; shows a notice on up-to-date/failure and a dialog when an update exists. */
    fun checkForAppUpdate() {
        launchAppUpdateCheck(manual = true)
    }

    /** Runs at most once per controller session, and only while the preference is enabled. */
    private fun maybeAutoCheckAppUpdate() {
        if (!_android.value.autoCheckAppUpdate) return
        if (!autoUpdateCheckStarted.compareAndSet(false, true)) return
        launchAppUpdateCheck(manual = false)
    }

    private fun launchAppUpdateCheck(manual: Boolean) {
        if (!_updateChecking.compareAndSet(false, true)) return
        scope.launch {
            try {
                when (val result = updateChecker.checkForUpdate(appVersion)) {
                    is AppUpdateCheckResult.UpdateAvailable -> {
                        _availableUpdate.value = result.info
                        if (manual || ignoredUpdateVersion != result.info.latestVersion) {
                            _updateDialog.value = result.info
                        }
                    }

                    AppUpdateCheckResult.UpToDate -> {
                        _availableUpdate.value = null
                        if (manual) emit(UiNotice(R.string.notice_update_up_to_date))
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (manual) emit(UiNotice(R.string.notice_update_check_failed))
            } finally {
                _updateChecking.value = false
            }
        }
    }

    /** Closes the global update prompt for this session while keeping the About update card. */
    fun dismissUpdateDialog() {
        _updateDialog.value?.let { ignoredUpdateVersion = it.latestVersion }
        _updateDialog.value = null
    }

    /** Persists an Android-local preset theme seed; never touches shared settings or the core. */
    fun setThemeSeed(seed: String) {
        _android.value = _android.value.copy(themeSeed = ThemeSeedPreset.normalize(seed))
        persistAndroid(requiresReload = false)
    }

    /** Persists a valid custom #RRGGBB seed; invalid input falls back to the default hex. */
    fun setCustomThemeColor(hex: String) {
        _android.value = _android.value.copy(customThemeColor = ThemeSeedPreset.normalizeCustomHex(hex))
        persistAndroid(requiresReload = false)
    }

    /**
     * Persists the latest in-memory settings. Using the newest snapshot inside
     * the mutex (instead of a captured transform) keeps rapid edits ordered:
     * a queued write can never resurrect an older MTU or package selection.
     */
    private fun persistAndroid(requiresReload: Boolean, afterSave: (() -> Unit)? = null) {
        scope.launch {
            settingsMutex.withLock {
                try {
                    val updated = _android.value
                    androidStore.save(updated)
                    if (requiresReload && _running.value) _reloadNeeded.value = true
                    afterSave?.invoke()
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_settings_save_failed, detail = error.message))
                }
            }
        }
    }

    fun setTunMtu(mtu: Int) {
        if (mtu !in 576..65535) return
        _android.value = _android.value.copy(tunMtu = mtu)
        persistAndroid(requiresReload = true)
    }

    fun setTunStack(stack: String) {
        val normalized = TunStackMode.normalize(stack)
        _android.value = _android.value.copy(tunStack = normalized)
        persistAndroid(requiresReload = true)
    }

    fun setTunAutoRoute(enabled: Boolean) {
        _android.value = _android.value.copy(tunAutoRoute = enabled)
        persistAndroid(requiresReload = true)
    }

    fun setTunStrictRoute(enabled: Boolean) {
        _android.value = _android.value.copy(tunStrictRoute = enabled)
        persistAndroid(requiresReload = true)
    }

    fun setLocalProxyEnabled(enabled: Boolean) {
        _android.value = _android.value.copy(localProxyEnabled = enabled)
        persistAndroid(requiresReload = true)
    }

    fun setLocalProxyPort(port: Int) {
        if (port !in 1024..65535) return
        _android.value = _android.value.copy(localProxyPort = port)
        persistAndroid(requiresReload = true)
    }

    /**
     * Commits the staged per-app proxy draft atomically: trims/deduplicates the
     * package list (never allowing our own package), persists Android-only
     * settings to android_settings.json, and when the core is running requests a
     * config rebuild/reload so the new include/exclude rules apply immediately.
     * Shared app_settings.json keys are never touched. [onResult] reports
     * (saved, coreWasRunning) from the controller IO scope after completion.
     */
    fun commitPerAppProxy(
        mode: String,
        packages: Collection<String>,
        onResult: (Boolean, Boolean) -> Unit = { _, _ -> },
    ) {
        val normalizedMode = when (mode) {
            PerAppProxyMode.ALLOW, PerAppProxyMode.DISALLOW -> mode
            else -> PerAppProxyMode.OFF
        }
        val normalizedPackages = PerAppPermissionPolicy.normalizePackages(packages, appContext?.packageName)
        val updated = _android.value.copy(
            perAppProxyMode = normalizedMode,
            perAppProxyPackages = normalizedPackages,
        )
        _android.value = updated
        scope.launch {
            settingsMutex.withLock {
                try {
                    androidStore.save(updated)
                    val wasRunning = _running.value
                    if (wasRunning) {
                        client.reloadCore()
                        _reloadNeeded.value = false
                        emit(UiNotice(R.string.notice_per_app_saved_restarting))
                    } else {
                        emit(UiNotice(R.string.notice_per_app_saved))
                    }
                    onResult(true, wasRunning)
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_settings_save_failed, detail = error.message))
                    onResult(false, false)
                }
            }
        }
    }

    fun saveWebDav(url: String, username: String, password: String) {
        val endpoint = WebDavEndpoint(url.trim(), username, password)
        _android.value = _android.value.copy(
            webDavUrl = endpoint.url,
            webDavUsername = endpoint.username,
            webDavPassword = endpoint.password,
        )
        persistAndroid(requiresReload = false) {
            emit(UiNotice(R.string.notice_webdav_saved))
        }
    }

    fun setClashMode(mode: String) {
        val desired = normalizeClashMode(mode, client.clashModes.value.modes)
        val persisted = persistedClashMode(desired)
        _shared.value = _shared.value.copy(clashMode = persisted)
        if (_running.value && client.connection.value == CoreConnectionState.CONNECTED) {
            client.setClashMode(desired)
        } else {
            launchSharedPatch(mapOf("ClashMode" to JsonPrimitive(persisted)))
        }
    }

    fun selectOutbound(groupTag: String, itemTag: String) {
        val group = client.groups.value.firstOrNull { it.tag == groupTag }
        if (group != null && !group.selectable) return
        client.selectOutbound(groupTag, itemTag)
    }

    fun testGroup(groupTag: String) {
        client.urlTest(groupTag)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            delay(testGroupTimeoutMs)
            val self = coroutineContext[Job]
            // Only the timer still registered for this group may clear its spinner;
            // a superseded timer that already passed delay() must not clear a newer run.
            if (self != null && groupTestJobs.remove(groupTag, self)) {
                _testingGroups.update { it - groupTag }
            }
        }
        // Replace (and cancel) any previous timer for the same group before the new
        // one starts, so a quick second tap never loses its in-progress indicator.
        groupTestJobs.put(groupTag, job)?.cancel()
        _testingGroups.update { it + groupTag }
        job.start()
    }

    // ------------------------------------------------------------------
    // Subscriptions / profiles / Mixin
    // ------------------------------------------------------------------

    private fun reloadProfilesLocked(): ProfileManager {
        val manager = newProfileManager()
        manager.load()
        _profiles.value = manager.profiles
        _activeProfileId.value = manager.activeProfileId
        return manager
    }

    fun refreshProfiles() {
        scope.launch {
            profileMutex.withLock {
                runCatching { reloadProfilesLocked() }
            }
        }
    }

    /**
     * Silently refreshes remote profiles whose update interval elapsed. Runs at
     * most once per five minutes (compare-and-set also blocks re-entry while a
     * run is in flight). A single failing subscription never blocks the rest and
     * never raises a user-facing error. Successful updates of the active profile
     * only mark reloadNeeded; the core is never restarted behind the user's back.
     */
    fun maybeAutoUpdateDueProfiles() {
        val nowMs = System.nanoTime() / 1_000_000L
        val lastMs = lastDueProfileUpdateAtMs.get()
        if (lastMs != 0L && nowMs - lastMs < DUE_PROFILE_UPDATE_INTERVAL_MS) return
        if (!lastDueProfileUpdateAtMs.compareAndSet(lastMs, nowMs)) return
        scope.launch {
            try {
                profileMutex.withLock {
                    val manager = reloadProfilesLocked()
                    val due = manager.profiles.filter { manager.isDue(it) }
                    if (due.isEmpty()) return@withLock
                    _profileBusy.value = true
                    try {
                        for (item in due) {
                            try {
                                val updated = manager.updateProfile(item) ?: continue
                                _profiles.value = manager.profiles
                                if (updated.id == manager.activeProfileId && _running.value) {
                                    _reloadNeeded.value = true
                                }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                // Best-effort background refresh: skip this subscription quietly.
                            }
                        }
                    } finally {
                        _profiles.value = manager.profiles
                        _profileBusy.value = false
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Foreground entry points must never fail because of background refresh.
            }
        }
    }

    /**
     * Shared import entry for the subscription URL field, clipboard paste and
     * scanned QR payloads: http(s) links stay online subscriptions, JSON objects
     * become local profiles, and anything else is rejected as an invalid URL.
     */
    fun importSubscription(url: String) {
        val trimmed = url.trim()
        val isHttp = trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)
        val isJson = trimmed.startsWith("{")
        if (!isHttp && !isJson) {
            emit(UiNotice(R.string.notice_invalid_subscription_url))
            return
        }
        scope.launch {
            profileMutex.withLock {
                _profileBusy.value = true
                try {
                    val manager = reloadProfilesLocked()
                    val item = if (isJson) {
                        val bytes = trimmed.toByteArray(StandardCharsets.UTF_8)
                        if (bytes.size > MAX_PROFILE_BYTES) {
                            throw IllegalArgumentException(
                                "配置内容超过 ${formatBackupBytes(MAX_PROFILE_BYTES)} 上限",
                            )
                        }
                        manager.importLocalText(trimmed, name = null)
                    } else {
                        manager.importOnline("", trimmed, intervalMinutes = 60)
                    }
                    ensureProfileActive(manager, item)
                    _profiles.value = manager.profiles
                    _activeProfileId.value = manager.activeProfileId
                    emit(UiNotice(R.string.notice_profile_imported, listOf(item.name)))
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_profile_import_failed, detail = error.message))
                } finally {
                    _profileBusy.value = false
                }
            }
        }
    }

    fun importLocalSubscription(uri: Uri) {
        scope.launch {
            profileMutex.withLock {
                _profileBusy.value = true
                var temp: Path? = null
                try {
                    val bytes = readUriBytes(uri, MAX_PROFILE_BYTES)
                    temp = context.cacheDir.toPath().resolve("profile-import-${UUID.randomUUID()}.json")
                    Files.write(temp, bytes)
                    val display = displayName(uri)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                    val manager = reloadProfilesLocked()
                    val imported = manager.importLocal(temp, display)
                    ensureProfileActive(manager, imported)
                    _profiles.value = manager.profiles
                    _activeProfileId.value = manager.activeProfileId
                    emit(UiNotice(R.string.notice_profile_imported, listOf(imported.name)))
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_profile_import_failed, detail = error.message))
                } finally {
                    if (temp != null) runCatching { Files.deleteIfExists(temp) }
                    _profileBusy.value = false
                }
            }
        }
    }

    fun activateProfile(id: String) {
        scope.launch {
            profileMutex.withLock {
                _profileBusy.value = true
                try {
                    val manager = reloadProfilesLocked()
                    val item = manager.findById(id) ?: run {
                        emit(UiNotice(R.string.notice_profile_missing))
                        return@withLock
                    }
                    val changed = manager.setActive(item)
                    _profiles.value = manager.profiles
                    _activeProfileId.value = manager.activeProfileId
                    if (changed) {
                        emit(UiNotice(R.string.notice_profile_activated, listOf(item.name)))
                        if (_running.value) {
                            client.reloadCore()
                            _reloadNeeded.value = false
                        }
                    }
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_profile_activate_failed, detail = error.message))
                } finally {
                    _profileBusy.value = false
                }
            }
        }
    }

    fun updateProfile(id: String) {
        scope.launch {
            profileMutex.withLock {
                // Publish the rotating indicator only once this request owns the
                // profile lock; a queued second request must not steal it early.
                _updatingProfileId.value = id
                _profileBusy.value = true
                try {
                    val manager = reloadProfilesLocked()
                    val item = manager.findById(id) ?: run {
                        emit(UiNotice(R.string.notice_profile_missing))
                        return@withLock
                    }
                    if (!item.isRemote || item.url.isBlank()) {
                        emit(UiNotice(R.string.notice_profile_local_not_updatable))
                        return@withLock
                    }
                    val updated = manager.updateProfile(item)
                    _profiles.value = manager.profiles
                    emit(UiNotice(R.string.notice_profile_updated, listOf(updated?.name ?: item.name)))
                    if (manager.activeProfileId == id && _running.value) {
                        client.reloadCore()
                        _reloadNeeded.value = false
                    }
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_profile_update_failed, detail = error.message))
                } finally {
                    _profileBusy.value = false
                    if (_updatingProfileId.value == id) _updatingProfileId.value = null
                }
            }
        }
    }

    fun deleteProfile(id: String) {
        scope.launch {
            profileMutex.withLock {
                _profileBusy.value = true
                try {
                    val manager = reloadProfilesLocked()
                    val item = manager.findById(id) ?: run {
                        emit(UiNotice(R.string.notice_profile_missing))
                        return@withLock
                    }
                    val wasActive = manager.activeProfileId == id
                    manager.delete(item)
                    _profiles.value = manager.profiles
                    _activeProfileId.value = manager.activeProfileId
                    emit(UiNotice(R.string.notice_profile_deleted, listOf(item.name)))
                    if (wasActive && _running.value) {
                        if (manager.profiles.isEmpty()) {
                            stopCore()
                        } else {
                            client.reloadCore()
                            _reloadNeeded.value = false
                        }
                    }
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_profile_delete_failed, detail = error.message))
                } finally {
                    _profileBusy.value = false
                }
            }
        }
    }

    /** Ask the quick-settings tile to re-read profiles after the active metadata changes. */
    private fun requestTileListeningRefresh() {
        val app = appContext ?: return
        runCatching {
            TileService.requestListeningState(
                app,
                ComponentName(app, SingboxMdTileService::class.java),
            )
        }
    }

    /**
     * Unified save for the subscription editor. New entries use addProfile (URL
     * downloads/validates; blank URL creates a local config); edits update only
     * the Windows-compatible metadata fields. No shared settings or other profile
     * fields are rewritten.
     */
    suspend fun saveProfile(
        editingId: String?,
        name: String,
        url: String,
        intervalMinutes: Int,
    ): Result<ProfileItem> = withContext(Dispatchers.IO) {
        profileMutex.withLock {
            _profileBusy.value = true
            try {
                val manager = reloadProfilesLocked()
                val saved = if (editingId == null) {
                    manager.addProfile(name, url, intervalMinutes)
                } else {
                    val existing = manager.findById(editingId)
                        ?: throw NoSuchElementException("Profile not found: $editingId")
                    manager.updateProfileMetadata(existing, name, url, intervalMinutes)
                }
                ensureProfileActive(manager, saved)
                _profiles.value = manager.profiles
                _activeProfileId.value = manager.activeProfileId
                if (editingId != null && manager.activeProfileId == editingId) {
                    requestTileListeningRefresh()
                }
                emit(UiNotice(R.string.notice_profile_saved, listOf(saved.name)))
                Result.success(saved)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                emit(UiNotice(R.string.notice_profile_save_failed, detail = error.message))
                Result.failure(error)
            } finally {
                _profileBusy.value = false
            }
        }
    }

    /** Reads the profile file body for local clipboard/QR sharing and config export. */
    suspend fun readProfileConfig(id: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val manager = newProfileManager()
            manager.load()
            val item = manager.findById(id) ?: throw NoSuchElementException("Profile not found: $id")
            manager.readProfileConfig(item)
        }
    }

    /** Writes the stored configuration JSON to a SAF CreateDocument URI. */
    suspend fun exportProfileConfig(id: String, uri: Uri): Result<Unit> {
        val text = readProfileConfig(id).getOrElse { return Result.failure(it) }
        return withContext(Dispatchers.IO) {
            runCatching {
                val output = context.contentResolver.openOutputStream(uri, "w")
                    ?: throw IllegalStateException("Cannot open output document")
                output.bufferedWriter(StandardCharsets.UTF_8).use { it.write(text) }
            }
        }
    }

    suspend fun readMixin(kind: MixinKind): String = withContext(Dispatchers.IO) {
        val file = coreDirectory.resolve(kind.fileName)
        if (!Files.isRegularFile(file)) "" else runCatching {
            Files.readAllBytes(file).toString(StandardCharsets.UTF_8)
        }.getOrDefault("")
    }

    /**
     * Validates and atomically writes an edited Mixin, preserving the user's
     * text and comments verbatim. Returns whether a hot reload is needed
     * (mixin enabled, content non-empty, VPN running); the caller decides when
     * to call [reloadCore]. The Mixin switch state is never changed here.
     */
    suspend fun saveMixin(kind: MixinKind, content: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val validation = MixinEditorValidator.validate(content, kind.fileName)
            if (!validation.isValid) {
                throw IllegalArgumentException(validation.errorMessage ?: "无效的 Mixin JSONC")
            }
            val needsReload = settingsMutex.withLock {
                writeTextAtomically(coreDirectory.resolve(kind.fileName), content)
                val enabled = when (kind) {
                    MixinKind.PRE -> _shared.value.enablePreMixin
                    MixinKind.POST -> _shared.value.enablePostMixin
                }
                val needed = _running.value && enabled && content.isNotBlank()
                if (needed) _reloadNeeded.value = true
                needed
            }
            refreshRuleSets()
            needsReload
        }
    }

    fun importMixin(kind: MixinKind, uri: Uri) {
        scope.launch {
            settingsMutex.withLock {
                try {
                    val bytes = readUriBytes(uri, MAX_MIXIN_BYTES)
                    val text = bytes.toString(StandardCharsets.UTF_8)
                    parseJsonObject(text, kind.fileName, allowEmpty = true)
                    writeTextAtomically(coreDirectory.resolve(kind.fileName), text)
                    val updated = persistSharedPatchLocked(mapOf(kind.sharedKey to JsonPrimitive(true)))
                    if (_running.value) {
                        when (kind) {
                            MixinKind.PRE -> _shared.value = updated.copy(enablePreMixin = true)
                            MixinKind.POST -> _shared.value = updated.copy(enablePostMixin = true)
                        }
                        _reloadNeeded.value = true
                    }
                    emit(UiNotice(R.string.notice_mixin_imported, listOf(kind.fileName)))
                    refreshRuleSets()
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_mixin_invalid, detail = error.message))
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Rule sets
    // ------------------------------------------------------------------

    private fun currentRuleSetBaseUrl(): String =
        _shared.value.ruleSetBaseUrl.trim().ifBlank { RuleSetManager.DEFAULT_BASE_URL }

    private fun activeProfilePathForRules(): Path? {
        val profiles = newProfileManager()
        return runCatching {
            profiles.load()
            profiles.activeProfilePath()?.takeIf { Files.isRegularFile(it) }
        }.getOrNull() ?: coreDirectory.resolve("config.json").takeIf { Files.isRegularFile(it) }
    }

    private fun refreshRulesLocked(manager: RuleSetManager = newRuleSetManager()): List<RuleSetFileInfo> {
        val activePath = activeProfilePathForRules()
        val shared = _shared.value
        val baseUrl = currentRuleSetBaseUrl()
        val scanned = manager.scan(
            activeConfigPath = activePath,
            enablePreMixin = shared.enablePreMixin,
            enablePostMixin = shared.enablePostMixin,
            includeRunningConfig = true,
            baseUrl = baseUrl,
        )
        _rules.value = scanned
        _pendingRuleCount.value = manager.countPendingRuleSets()
        return scanned
    }

    fun refreshRuleSets(onDone: (() -> Unit)? = null) {
        scope.launch {
            ruleMutex.withLock {
                try {
                    refreshRulesLocked()
                    onDone?.invoke()
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_rule_scan_failed, detail = error.message))
                }
            }
        }
    }

    fun repairMissingRuleSets() {
        launchRuleTask { manager, job ->
            repairMissingWithManager(manager, job, notifyWhenNothingMissing = true)
        }
    }

    fun updateAllRuleSets() {
        launchRuleTask { manager, job ->
            ruleMutex.withLock {
                if (!job.isActive) return@withLock
                val baseUrl = currentRuleSetBaseUrl()
                val shared = _shared.value
                val activePath = activeProfilePathForRules()
                refreshRulesLocked(manager)
                _ruleBusy.value = true
                val results = try {
                    manager.updateAll(
                        coreRunning = _running.value,
                        baseUrl = baseUrl,
                        activeConfigPath = activePath,
                        enablePreMixin = shared.enablePreMixin,
                        enablePostMixin = shared.enablePostMixin,
                        force = true,
                        parallelism = RuleSetManager.DOWNLOAD_PARALLELISM,
                        onProgress = { done, total -> _ruleProgress.value = RuleProgressUi(done, total) },
                    )
                } finally {
                    _ruleBusy.value = false
                }
                if (job.isActive) {
                    finishRuleActionLocked(results, cancelled = !job.isActive)
                }
            }
        }
    }

    private fun launchRuleTask(
        onStart: suspend () -> Unit = {},
        block: suspend (RuleSetManager, Job) -> Unit,
    ): Job {
        var createdManager: RuleSetManager? = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val job = coroutineContext[Job] ?: error("missing job")
                if (!job.isActive) return@launch
                onStart()
                if (!job.isActive) return@launch
                val manager = newRuleSetManager(currentRuleSetBaseUrl())
                createdManager = manager
                activeRuleManager = manager
                block(manager, job)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                emit(UiNotice(R.string.notice_rules_action_failed, detail = error.message))
            } finally {
                synchronized(ruleJobLock) {
                    if (activeRuleManager === createdManager) activeRuleManager = null
                }
                if (ruleActionJob === coroutineContext[Job]) {
                    _ruleBusy.value = false
                    _ruleProgress.value = null
                }
                refreshRulesSafely()
            }
        }
        synchronized(ruleJobLock) {
            if (ruleActionJob?.isActive == true) return job // another rule task is already running
            ruleActionJob = job
            job.start()
        }
        return job
    }

    private suspend fun repairMissingWithManager(
        manager: RuleSetManager,
        job: Job,
        notifyWhenNothingMissing: Boolean = false,
    ): Boolean {
        return ruleMutex.withLock {
            if (!job.isActive) return@withLock false
            val baseUrl = currentRuleSetBaseUrl()
            val shared = _shared.value
            val activePath = activeProfilePathForRules()
            val scanned = manager.scan(
                activeConfigPath = activePath,
                enablePreMixin = shared.enablePreMixin,
                enablePostMixin = shared.enablePostMixin,
                includeRunningConfig = false,
                baseUrl = baseUrl,
            )
            _rules.value = scanned
            val missingManaged = scanned.filter { it.status == RuleSetStatus.MISSING && it.isUpdatable }
            val missingCustom = scanned.filter { it.status == RuleSetStatus.MISSING && !it.isUpdatable }.map { it.fileName }
            if (missingManaged.isEmpty()) {
                if (notifyWhenNothingMissing && job.isActive) {
                    if (missingCustom.isNotEmpty()) {
                        emit(UiNotice(R.string.notice_rules_custom_missing_manual, listOf(missingCustom.size, missingCustom.take(3).joinToString("、"))))
                    } else {
                        emit(UiNotice(R.string.notice_rules_none_missing))
                    }
                }
                return@withLock true
            }
            _ruleBusy.value = true
            val results = try {
                manager.updateAll(
                    coreRunning = _running.value,
                    baseUrl = baseUrl,
                    activeConfigPath = activePath,
                    enablePreMixin = shared.enablePreMixin,
                    enablePostMixin = shared.enablePostMixin,
                    force = false,
                    onlyMissing = true,
                    onlyUpdatable = true,
                    parallelism = RuleSetManager.DOWNLOAD_PARALLELISM,
                    onProgress = { done, total -> _ruleProgress.value = RuleProgressUi(done, total) },
                )
            } finally {
                _ruleBusy.value = false
            }
            if (job.isActive) {
                finishRuleActionLocked(results, cancelled = false, missingCustomNames = missingCustom)
            }
            job.isActive
        }
    }

    fun cancelRuleSetTask() {
        val running = synchronized(ruleJobLock) { ruleActionJob }
        runCatching { activeRuleManager?.cancelInFlight() }
        running?.cancel()
        _ruleBusy.value = false
        _ruleProgress.value = null
        emit(UiNotice(R.string.notice_rules_task_cancelled))
    }

    private fun finishRuleActionLocked(
        results: List<RuleSetAcquireResult>,
        cancelled: Boolean = false,
        missingCustomNames: List<String> = emptyList(),
    ) {
        refreshRulesSafely()
        val succeeded = results.count { it.succeeded }
        val pending = results.count { it.outcome == RuleSetOutcome.PENDING }
        val failures = results.filterNot { it.succeeded }
        if (pending > 0 && _running.value) _reloadNeeded.value = true
        val detailParts = ArrayList<String>()
        failures.take(3).forEach { result ->
            detailParts.add("${result.fileName}: ${result.error ?: result.outcome.name.lowercase(Locale.ROOT)}")
        }
        if (missingCustomNames.isNotEmpty()) {
            emit(UiNotice(
                R.string.notice_rules_custom_missing_manual,
                listOf(missingCustomNames.size, missingCustomNames.take(3).joinToString("、")),
            ))
        }
        if (cancelled) {
            emit(UiNotice(R.string.notice_rules_task_cancelled))
            return
        }
        if (results.isNotEmpty()) {
            emit(UiNotice(R.string.notice_rules_updated, listOf(succeeded, results.size, pending), detailParts.joinToString("; ").ifBlank { null }))
        }
    }

    /**
     * Runs AFTER completeRestoreLocked so the user gets immediate restore
     * confirmation without waiting on rule-set downloads. Uses a background
     * rule task (progress + cancel available on the Rule Sets screen).
     */
    private fun schedulePostRestoreMissingRuleSets() {
        launchRuleTask { manager, job ->
            // Silent start after restore: only reports when done (or if failures/custom sets exist).
            repairMissingWithManager(manager, job, notifyWhenNothingMissing = false)
        }
    }

    private fun refreshRulesSafely() {
        try {
            refreshRulesLocked()
        } catch (_: Exception) {
            // Best-effort UI list refresh after rule tasks.
        }
    }

    /**
     * Auto-updates rule sets when enabled, on Wi-Fi only, and once the interval
     * has elapsed. Interval follows the active/first remote profile's update
     * interval (mirroring subscription auto-update); falls back to
     * RuleSetUpdateIntervalHours (default 24h) when no remote profile sets one.
     * Timestamp is persisted in a local-only file so app_settings.json and
     * sharedHash are never touched.
     */
    fun maybeAutoUpdateRuleSets(forceIgnoreWifiForTest: Boolean = false) {
        // Check Wi-Fi before consuming the throttle window so opening on mobile
        // data does not suppress a subsequent Wi-Fi check for 5 minutes.
        if (!forceIgnoreWifiForTest && !isOnWifi()) return
        val nowMs = System.nanoTime() / 1_000_000L
        val lastMs = lastDueRuleSetUpdateAtMs.get()
        if (lastMs != 0L && nowMs - lastMs < DUE_PROFILE_UPDATE_INTERVAL_MS) return
        if (!lastDueRuleSetUpdateAtMs.compareAndSet(lastMs, nowMs)) return
        scope.launch {
            try {
                val sharedSettings = runCatching { astStore.readSharedSettings() }.getOrNull() ?: return@launch
                val enabled = (sharedSettings["AutoUpdateRuleSets"] as? JsonPrimitive)?.booleanOrNull ?: true
                if (!enabled) return@launch
                if (!forceIgnoreWifiForTest && !isOnWifi()) return@launch

                val intervalHours = resolveEffectiveRuleSetIntervalHours(sharedSettings)
                val lastUpdateMs = readRuleSetLastUpdateMs()
                val intervalMs = intervalHours.toLong().coerceAtLeast(1L) * 3_600_000L
                if (lastUpdateMs > 0L && System.currentTimeMillis() - lastUpdateMs < intervalMs) return@launch
                if (_ruleBusy.value || synchronized(ruleJobLock) { ruleActionJob?.isActive == true }) return@launch

                // Run silently without user snackbar noise; .pending keeps running core untouched.
                val job = launchRuleTask { manager, job ->
                    ruleMutex.withLock {
                        if (!job.isActive || (!forceIgnoreWifiForTest && !isOnWifi())) return@withLock
                        val baseUrl = currentRuleSetBaseUrl()
                        val shared = _shared.value
                        val activePath = activeProfilePathForRules()
                        _ruleBusy.value = true
                        try {
                            manager.updateAll(
                                coreRunning = _running.value,
                                baseUrl = baseUrl,
                                activeConfigPath = activePath,
                                enablePreMixin = shared.enablePreMixin,
                                enablePostMixin = shared.enablePostMixin,
                                force = true,
                                parallelism = RuleSetManager.DOWNLOAD_PARALLELISM,
                                onProgress = { done, total -> _ruleProgress.value = RuleProgressUi(done, total) },
                            )
                        } finally {
                            _ruleBusy.value = false
                        }
                        writeRuleSetLastUpdateMs(System.currentTimeMillis())
                        lastDueRuleSetUpdateAtMs.set(0L)
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Background rule update never surfaces errors to foreground users.
            }
        }
    }

    internal fun resolveEffectiveRuleSetIntervalHoursForTest(): Int =
        resolveEffectiveRuleSetIntervalHours(runCatching { astStore.readSharedSettings() }.getOrDefault(JsonObject(emptyMap())))

    private fun resolveEffectiveRuleSetIntervalHours(settings: JsonObject): Int {
        try {
            val manager = ProfileManager(coreDirectory)
            manager.load()
            val profiles = manager.profiles
            val activeId = settings["ActiveProfileId"] as? JsonPrimitive
            val active = profiles.firstOrNull { it.id == activeId?.content && it.isRemote && it.updateIntervalMinutes > 0 }
            val chosen = active ?: profiles.firstOrNull { it.isRemote && it.updateIntervalMinutes > 0 }
            if (chosen != null) {
                val hours = kotlin.math.ceil(chosen.updateIntervalMinutes / 60.0).toInt()
                return hours.coerceIn(1, 8760)
            }
        } catch (_: Exception) {
            // Fall back to shared RuleSetUpdateIntervalHours below.
        }
        val fallback = (settings["RuleSetUpdateIntervalHours"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() ?: 24
        return fallback.coerceIn(1, 8760)
    }

    private val ruleSetTimestampFile: Path get() = coreDirectory.resolve(".rule_sets_last_update")

    private fun readRuleSetLastUpdateMs(): Long {
        return runCatching {
            if (!Files.isRegularFile(ruleSetTimestampFile)) 0L
            else Files.readAllBytes(ruleSetTimestampFile).toString(StandardCharsets.UTF_8).trim().toLongOrNull() ?: 0L
        }.getOrDefault(0L)
    }

    private fun writeRuleSetLastUpdateMs(value: Long) {
        runCatching {
            Files.createDirectories(coreDirectory)
            Files.write(ruleSetTimestampFile, value.toString().toByteArray(StandardCharsets.UTF_8))
        }
    }

    private fun isOnWifi(): Boolean {
        val ctx = appContext ?: return true // JVM tests inject local HTTP servers; allow by default.
        return runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return@runCatching false
            val network = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }.getOrDefault(false)
    }

    // ------------------------------------------------------------------
    // WebDAV and local backup restore
    // ------------------------------------------------------------------

    private fun currentEndpoint(): WebDavEndpoint {
        val saved = _android.value
        return WebDavEndpoint(saved.webDavUrl, saved.webDavUsername, saved.webDavPassword)
    }

    private fun refreshSyncStateLocked(manager: BackupRestoreManager = newBackupManager()) {
        _syncState.value = runCatching { manager.loadSyncState() }.getOrNull()
    }

    fun refreshSyncState() {
        scope.launch {
            backupMutex.withLock { refreshSyncStateLocked() }
        }
    }

    private suspend fun persistEndpointLocked(endpoint: WebDavEndpoint) {
        settingsMutex.withLock {
            val updated = _android.value.copy(
                webDavUrl = endpoint.url.trim(),
                webDavUsername = endpoint.username,
                webDavPassword = endpoint.password,
            )
            androidStore.save(updated)
            _android.value = updated
        }
    }

    fun testWebDav(url: String, username: String, password: String) {
        val endpoint = WebDavEndpoint(url.trim(), username, password)
        if (endpoint.url.isEmpty()) {
            emit(UiNotice(R.string.notice_webdav_url_missing))
            return
        }
        scope.launch {
            backupMutex.withLock {
                _backupBusy.value = true
                try {
                    val probe = newBackupManager().probeRemote(endpoint)
                    // Only replace the previously working endpoint after a
                    // successful probe; a failed test keeps the saved config.
                    persistEndpointLocked(endpoint)
                    emit(
                        UiNotice(
                            if (probe.exists) R.string.notice_webdav_connected_existing
                            else R.string.notice_webdav_connected_empty,
                            detail = probe.lastModified,
                        ),
                    )
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_webdav_test_failed, detail = error.message))
                } finally {
                    _backupBusy.value = false
                }
            }
        }
    }

    /** Saves any edited endpoint draft without reloading the core when it changed. */
    private suspend fun persistEndpointIfChangedLocked(endpoint: WebDavEndpoint) {
        settingsMutex.withLock {
            val saved = _android.value
            val changed = endpoint.url != saved.webDavUrl ||
                endpoint.username != saved.webDavUsername ||
                endpoint.password != saved.webDavPassword
            if (changed) {
                val updated = saved.copy(
                    webDavUrl = endpoint.url,
                    webDavUsername = endpoint.username,
                    webDavPassword = endpoint.password,
                )
                androidStore.save(updated)
                _android.value = updated
            }
        }
    }

    fun backupNow() = backupNow(
        _android.value.webDavUrl,
        _android.value.webDavUsername,
        _android.value.webDavPassword,
    )

    /**
     * Cloud backup using the endpoint currently shown in the form. A changed
     * draft is persisted first (without a core reload) so backup never silently
     * targets the previously saved server.
     */
    fun backupNow(url: String, username: String, password: String) {
        val endpoint = WebDavEndpoint(url.trim(), username, password)
        if (endpoint.url.isBlank()) {
            emit(UiNotice(R.string.notice_webdav_url_missing))
            return
        }
        scope.launch {
            backupMutex.withLock {
                _backupBusy.value = true
                _backupConflict.value = null
                try {
                    persistEndpointIfChangedLocked(endpoint)
                    val manager = newBackupManager()
                    val result = manager.autoBackup(endpoint)
                    refreshSyncStateLocked(manager)
                    when (result.status) {
                        AutoBackupStatus.UPLOADED -> emit(
                            UiNotice(
                                R.string.notice_backup_uploaded,
                                listOf(result.revision, formatBackupBytes(result.payloadBytes)),
                            ),
                        )

                        AutoBackupStatus.SKIPPED_NO_CHANGES -> emit(UiNotice(R.string.notice_backup_up_to_date))
                        AutoBackupStatus.SKIPPED_REMOTE_NEWER -> {
                            // autoBackup already probed the remote manifest; reuse its
                            // snapshot and the freshly reloaded local baseline instead of
                            // issuing a second HEAD/PROPFIND/GET round.
                            val localRevision = (_syncState.value?.lastSyncedRevision ?: 0).coerceAtLeast(0)
                            _backupConflict.value = BackupConflictUi(
                                remoteSourceDevice = result.remoteSourceDevice,
                                remoteUpdatedAt = result.remoteUpdatedAt,
                                remoteLastModified = result.remoteLastModified,
                                suggestedRevision = maxOf(localRevision, result.revision.coerceAtLeast(0)) + 1,
                            )
                        }

                        AutoBackupStatus.FAILED -> emit(
                            UiNotice(R.string.notice_backup_failed, detail = result.errorMessage),
                        )
                    }
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_backup_failed, detail = error.message))
                } finally {
                    _backupBusy.value = false
                }
            }
        }
    }

    fun dismissBackupConflict() {
        _backupConflict.value = null
    }

    /** Conflict resolution path 1: download cloud, restore safely, recompute local baseline. */
    fun pullCloudAndRestore() {
        _backupConflict.value = null
        restoreFromCloud(R.string.notice_restore_done)
    }

    /** Conflict resolution path 2: explicit user override, monotonic revision, no data merge. */
    fun forcePushCloud() {
        val endpoint = currentEndpoint()
        if (endpoint.url.isBlank()) {
            emit(UiNotice(R.string.notice_webdav_url_missing))
            return
        }
        scope.launch {
            backupMutex.withLock {
                _backupBusy.value = true
                _backupConflict.value = null
                try {
                    val manager = newBackupManager()
                    val result = manager.forceBackup(endpoint)
                    refreshSyncStateLocked(manager)
                    emit(
                        UiNotice(
                            R.string.notice_backup_uploaded,
                            listOf(
                                result.manifest?.revision ?: 0,
                                formatBackupBytes(result.payloadBytes),
                            ),
                        ),
                    )
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_backup_failed, detail = error.message))
                } finally {
                    _backupBusy.value = false
                }
            }
        }
    }

    fun restoreFromCloud() = restoreFromCloud(
        _android.value.webDavUrl,
        _android.value.webDavUsername,
        _android.value.webDavPassword,
    )

    /** Cloud restore using the current form draft; persists a changed endpoint first. */
    fun restoreFromCloud(url: String, username: String, password: String) =
        restoreFromCloud(R.string.notice_restore_done, url, username, password)

    private fun restoreFromCloud(@androidx.annotation.StringRes successRes: Int) =
        restoreFromCloud(
            successRes,
            _android.value.webDavUrl,
            _android.value.webDavUsername,
            _android.value.webDavPassword,
        )

    private fun restoreFromCloud(
        @androidx.annotation.StringRes successRes: Int,
        url: String,
        username: String,
        password: String,
    ) {
        val endpoint = WebDavEndpoint(url.trim(), username, password)
        if (endpoint.url.isBlank()) {
            emit(UiNotice(R.string.notice_webdav_url_missing))
            return
        }
        scope.launch {
            backupMutex.withLock {
                _backupBusy.value = true
                _backupConflict.value = null
                try {
                    persistEndpointIfChangedLocked(endpoint)
                    val manager = newBackupManager()
                    val result = manager.restoreFromWebDav(
                        endpoint = endpoint,
                        repairMissingRuleSets = false,
                    )
                    completeRestoreLocked(result.filesRestored, 0, successRes)
                    schedulePostRestoreMissingRuleSets()
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_restore_failed, detail = error.message))
                } finally {
                    _backupBusy.value = false
                }
            }
        }
    }

    fun exportLocalBackup(uri: Uri) {
        scope.launch {
            backupMutex.withLock {
                _backupBusy.value = true
                try {
                    // Local exports may be shared; never include the saved WebDAV password.
                    val bytes = newBackupManager().createBackup(sanitizeCredentials = true)
                    val output = context.contentResolver.openOutputStream(uri, "w")
                        ?: throw IllegalStateException("Cannot open output document")
                    output.use { it.write(bytes) }
                    emit(UiNotice(R.string.notice_backup_exported, listOf(formatBackupBytes(bytes.size))))
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_backup_export_failed, detail = error.message))
                } finally {
                    _backupBusy.value = false
                }
            }
        }
    }

    fun importLocalBackup(uri: Uri) {
        scope.launch {
            backupMutex.withLock {
                _backupBusy.value = true
                try {
                    val bytes = readUriBytes(uri, MAX_BACKUP_BYTES)
                    val manager = newBackupManager()
                    val result = manager.restore(
                        zipBytes = bytes,
                        repairMissingRuleSets = false,
                    )
                    completeRestoreLocked(result.filesRestored, 0, R.string.notice_restore_done)
                    schedulePostRestoreMissingRuleSets()
                } catch (error: Exception) {
                    emit(UiNotice(R.string.notice_restore_failed, detail = error.message))
                } finally {
                    _backupBusy.value = false
                }
            }
        }
    }

    /**
     * Called while backupMutex is held. Restored files can replace every shared
     * setting, so reload in-memory state, then ask :bg to rebuild/hot-switch.
     */
    private suspend fun completeRestoreLocked(filesRestored: Int, missingSets: Int, successRes: Int) {
        val oldLanguage = _shared.value.language
        reloadSettingsFromDisk()
        val newLanguage = _shared.value.language
        val profileRefresh = runCatching { reloadProfilesLocked() }
        val ruleRefresh = runCatching { refreshRulesLocked() }
        runCatching { refreshSyncStateLocked() }
        val refreshFailure = profileRefresh.exceptionOrNull() ?: ruleRefresh.exceptionOrNull()
        if (refreshFailure != null) {
            emit(UiNotice(R.string.notice_restore_failed, detail = refreshFailure.message))
            return
        }
        if (_running.value) {
            client.reloadCore()
            _reloadNeeded.value = false
        }
        emit(UiNotice(successRes, listOf(filesRestored, missingSets)))
        if (newLanguage != oldLanguage) {
            withContext(Dispatchers.Main.immediate) {
                runCatching { AppLocales.apply(newLanguage) }
            }
        }
    }

    // ------------------------------------------------------------------
    // Installed apps
    // ------------------------------------------------------------------

    /** Launches the installed-app scan only once, when the picker/connection labels need it. */
    fun ensureInstalledAppsLoaded() {
        if (_installedApps.value.isNotEmpty() || _appsLoading.value) return
        loadInstalledApps()
    }

    @Suppress("DEPRECATION")
    fun loadInstalledApps(force: Boolean = false) {
        val provider = installedAppsProvider
        if (appContext == null && provider == null) return
        if (_appsLoading.value || (!force && _installedApps.value.isNotEmpty())) return
        // Reserve the loading slot synchronously so a permission-result callback and
        // the ON_RESUME observer cannot queue duplicate PackageManager scans.
        _appsLoading.value = true
        scope.launch {
            try {
                val result = provider?.invoke() ?: run {
                    val pm = context.packageManager
                    val infos = pm.getInstalledApplications(0)
                    val own = context.packageName
                    infos.asSequence()
                        .filter { it.packageName != own }
                        .map { info ->
                            val isSystem = info.flags.and(ApplicationInfo.FLAG_SYSTEM) != 0 ||
                                info.flags.and(ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                            InstalledApp(
                                packageName = info.packageName,
                                label = runCatching { pm.getApplicationLabel(info).toString() }
                                    .getOrDefault(info.packageName),
                                isSystem = isSystem,
                            )
                        }
                        .sortedWith(compareBy<InstalledApp> { it.isSystem }.thenBy { it.label.lowercase(Locale.getDefault()) })
                        .toList()
                }
                _installedApps.value = result
                _appsLoadFailed.value = false
            } catch (_: SecurityException) {
                // Missing OEM installed-app permission is an expected, recoverable
                // state: the picker renders its inline grant empty state instead.
                _installedApps.value = emptyList()
                _appsLoadFailed.value = true
            } catch (error: Exception) {
                _appsLoadFailed.value = true
                emit(UiNotice(R.string.notice_apps_load_failed, detail = error.message))
            } finally {
                _appsLoading.value = false
            }
        }
    }

    fun ensureNativeVersion() {
        if (_nativeVersion.value.isNotBlank()) return
        loadNativeVersion()
    }

    // ------------------------------------------------------------------
    // ContentResolver helpers
    // ------------------------------------------------------------------

    private fun displayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readUriBytes(uri: Uri, limit: Int): ByteArray {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot open input document")
        return input.use { readLimited(it, limit) }
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw IllegalStateException("File exceeds ${formatBackupBytes(limit)} limit")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun writeTextAtomically(target: Path, text: String) {
        val parent = target.parent
        if (parent != null) Files.createDirectories(parent)
        val temp = target.resolveSibling(".${target.fileName}.${UUID.randomUUID()}.tmp")
        try {
            Files.write(temp, text.toByteArray(StandardCharsets.UTF_8))
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    private fun formatBackupBytes(bytes: Int): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    override fun close() {
        cancelConnectivityCheck(resetProxy = false)
        groupTestJobs.clear()
        runCatching { client.close() }
        scope.cancel()
        if (ownsHttpClient && sharedHttpClientDelegate.isInitialized()) {
            runCatching { sharedHttpClient.dispatcher.executorService.shutdown() }
            runCatching { sharedHttpClient.connectionPool.evictAll() }
        }
    }

    companion object {
        private const val CORE_START_PROTECTION_WINDOW_NANOS: Long = 16_000_000_000L
        private const val CONNECTIVITY_AUTO_DELAY_MS = 1_200L
        private const val MAX_PROFILE_BYTES = 16 * 1024 * 1024
        private const val MAX_MIXIN_BYTES = 2 * 1024 * 1024
        private const val MAX_BACKUP_BYTES = 64 * 1024 * 1024
    }
}

private fun installedAppVersion(application: Application): String = runCatching {
    val context = application.applicationContext
    context.packageManager.getPackageInfo(context.packageName, 0).versionName
}.getOrNull()?.takeIf { it.isNotBlank() } ?: FALLBACK_APP_VERSION

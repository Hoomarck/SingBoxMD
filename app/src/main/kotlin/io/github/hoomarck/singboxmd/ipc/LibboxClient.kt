package io.github.hoomarck.singboxmd.ipc

import android.content.Context
import android.content.Intent
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.hoomarck.singboxmd.coresync.AppSettingsAstStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import java.nio.file.Path

/**
 * Main-process client for the background core.
 *
 * All kernel interaction is through libbox's CommandClient/CommandServer Unix
 * domain socket. No HTTP controller or network port is exposed. State is
 * published as immutable StateFlow snapshots for Compose or any other observer.
 */
class LibboxClient internal constructor(
    filesDir: Path,
    private val runtimeBridge: BoxRuntimeBridge,
    private val commandFactory: CommandBridgeFactory,
    private val reconnectDelaysMs: List<Long>,
    private val statusIntervalNanos: Long,
    logCapacity: Int,
    private val processMarker: CoreProcessMarker = CoreProcessMarker(filesDir),
) : AutoCloseable {
    /** Android-facing constructor used by the debug shell and Phase 5 UI. */
    constructor(
        context: Context,
        runtimeBridge: BoxRuntimeBridge = AndroidBoxRuntimeBridge(context),
        commandFactory: CommandBridgeFactory = NativeLibboxCommandBridgeFactory(),
        reconnectDelaysMs: List<Long> = DEFAULT_RECONNECT_DELAYS_MS,
        statusIntervalNanos: Long = DEFAULT_STATUS_INTERVAL_NANOS,
        logCapacity: Int = LogRingBuffer.DEFAULT_CAPACITY,
    ) : this(
        filesDir = context.applicationContext.filesDir.toPath(),
        runtimeBridge = runtimeBridge,
        commandFactory = commandFactory,
        reconnectDelaysMs = reconnectDelaysMs,
        statusIntervalNanos = statusIntervalNanos,
        logCapacity = logCapacity,
        processMarker = CoreProcessMarker.forContext(context),
    )

    private val settingsStore = AppSettingsAstStore(filesDir)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Outlives scope so native bridge teardown in close() can finish off the
    // caller's thread even after scope is cancelled.
    private val teardownScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val logBuffer = LogRingBuffer(logCapacity)

    @Volatile
    private var shouldRun = false
    @Volatile
    private var connectionsObserved = false
    private var generation = 0L
    private var activeBridge: CommandBridge? = null
    private var reconnectJob: Job? = null
    private var disconnectSignal: CompletableDeferred<String?>? = null
    private val lifecycleObservers = LinkedHashMap<LifecycleOwner, DefaultLifecycleObserver>()

    private val _connection = MutableStateFlow(CoreConnectionState.DISCONNECTED)
    val connection = _connection.asStateFlow()

    private val _status = MutableStateFlow(CoreStatusSnapshot())
    val status = _status.asStateFlow()

    private val _groups = MutableStateFlow<List<OutboundGroupSnapshot>>(emptyList())
    val groups = _groups.asStateFlow()

    private val _outbounds = MutableStateFlow<List<OutboundItemSnapshot>>(emptyList())
    val outbounds = _outbounds.asStateFlow()

    private val _clashModes = MutableStateFlow(ClashModesSnapshot())
    val clashModes = _clashModes.asStateFlow()

    private val _connections = MutableStateFlow<List<ConnectionSnapshot>>(emptyList())
    val connections = _connections.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntrySnapshot>>(emptyList())
    val logs = _logs.asStateFlow()

    private val _defaultLogLevel = MutableStateFlow(0)
    val defaultLogLevel = _defaultLogLevel.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError = _lastError.asStateFlow()

    // Last error raised by launchCommand; guarded by stateLock. Only this exact
    // error may be cleared when a later command succeeds.
    private var lastCommandError: String? = null

    @Volatile
    private var lastCoreTransitionAtNanos: Long? = null

    /**
     * A command-stream disconnect caused by the core hot-reloading (or another
     * expected IPC cancellation while :bg is still alive) is transient: the
     * client reconnects on its own. Suppress it as a UI error, but only for
     * gRPC/UDS Canceled / context canceled wording or a command stream ending
     * with EOF while reloading / :bg is alive. Real startup, config or ruleset
     * failures keep flowing through reportExternalError untouched.
     */
    private fun recordIpcStreamError(message: String) {
        if (message.isBlank()) return
        if (isExpectedTransientCancelation(message)) return
        synchronized(stateLock) { _lastError.value = message }
    }

    private fun isExpectedTransientCancelation(message: String): Boolean {
        if (!isTransientIpcCancelation(message)) return false
        val transitionAt = lastCoreTransitionAtNanos
        val reloading = transitionAt != null &&
            (System.nanoTime() - transitionAt) in 0..CORE_TRANSITION_TRANSIENT_WINDOW_NANOS
        val coreAlive = runCatching { processMarker.isRunning() }.getOrDefault(false)
        return reloading || coreAlive
    }

    /** A normal status frame after reconnect clears only stale cancellation notices. */
    private fun clearTransientIpcError() {
        synchronized(stateLock) {
            val current = _lastError.value ?: return
            if (isTransientIpcCancelation(current)) _lastError.value = null
        }
    }

    private fun ifCurrent(generationAtRequest: Long, block: () -> Unit) {
        synchronized(stateLock) {
            if (shouldRun && generationAtRequest == generation) block()
        }
    }

    private inner class Handler(private val handlerGeneration: Long) : CommandBridgeHandler {
        override fun onConnected() {
            ifCurrent(handlerGeneration) { _connection.value = CoreConnectionState.CONNECTED }
        }

        override fun onDisconnected(message: String) {
            ifCurrent(handlerGeneration) {
                _connection.value = CoreConnectionState.DISCONNECTED
                if (message.isNotBlank()) recordIpcStreamError(message)
                disconnectSignal?.complete(message.ifBlank { null })
            }
        }

        override fun onClearLogs() {
            ifCurrent(handlerGeneration) {
                logBuffer.clear()
                _logs.value = emptyList()
            }
        }

        override fun onDefaultLogLevel(level: Int) {
            ifCurrent(handlerGeneration) { _defaultLogLevel.value = level }
        }

        override fun onClashModesInitialized(modes: List<String>, currentMode: String) {
            ifCurrent(handlerGeneration) { _clashModes.value = ClashModesSnapshot(modes, currentMode) }
        }

        override fun onClashModeUpdated(mode: String) {
            ifCurrent(handlerGeneration) {
                val previous = _clashModes.value
                _clashModes.value = previous.copy(
                    modes = if (mode in previous.modes || mode.isBlank()) previous.modes else previous.modes + mode,
                    currentMode = mode,
                )
            }
        }

        override fun onGroups(groups: List<OutboundGroupSnapshot>) {
            ifCurrent(handlerGeneration) { _groups.value = groups }
        }

        override fun onOutbounds(outbounds: List<OutboundItemSnapshot>) {
            ifCurrent(handlerGeneration) { _outbounds.value = outbounds }
        }

        override fun onLogs(entries: List<LogEntrySnapshot>) {
            if (entries.isEmpty()) return
            ifCurrent(handlerGeneration) {
                logBuffer.addAll(entries)
                _logs.value = logBuffer.snapshot()
            }
        }

        override fun onStatus(status: CoreStatusSnapshot) {
            ifCurrent(handlerGeneration) {
                _status.value = status
                clearTransientIpcError()
            }
        }

        override fun onConnections(connections: List<ConnectionSnapshot>) {
            ifCurrent(handlerGeneration) { _connections.value = connections }
        }
    }

    /** Starts/re-arms the reconnecting CommandClient stream. Idempotent while active. */
    fun connect() {
        synchronized(stateLock) {
            shouldRun = true
            if (reconnectJob?.isActive == true) return
            reconnectJob = scope.launch { reconnectLoop() }
        }
    }

    /**
     * Requests connection snapshot mapping only while the Connections UI is
     * visible. The observation flag survives reconnects and is re-applied to
     * every newly created bridge; native bridge calls happen on the IO scope.
     */
    fun setConnectionsObserved(observed: Boolean) {
        connectionsObserved = observed
        scope.launch {
            val bridge = synchronized(stateLock) { activeBridge } ?: return@launch
            runCatching { bridge.setConnectionsObserved(observed) }
        }
    }

    /** Explicitly closes the subscription stream and stops automatic reconnect. */
    fun disconnect() {
        val bridgeToClose: CommandBridge?
        val signal: CompletableDeferred<String?>?
        synchronized(stateLock) {
            shouldRun = false
            generation++
            _connection.value = CoreConnectionState.DISCONNECTED
            // These snapshots describe the live tunnel; never expose stale
            // traffic/connection data after the IPC session was deliberately closed.
            _status.value = CoreStatusSnapshot()
            _connections.value = emptyList()
            signal = disconnectSignal
            disconnectSignal = null
            reconnectJob?.cancel()
            reconnectJob = null
            bridgeToClose = activeBridge
            activeBridge = null
        }
        signal?.complete(null)
        if (bridgeToClose != null) {
            scope.launch {
                runCatching { bridgeToClose.disconnect() }
                runCatching { bridgeToClose.close() }
            }
        }
    }

    private suspend fun reconnectLoop() {
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            val currentGeneration: Long
            val signal = CompletableDeferred<String?>()
            synchronized(stateLock) {
                if (!shouldRun) return
                currentGeneration = ++generation
                disconnectSignal = signal
                _connection.value = CoreConnectionState.CONNECTING
            }
            var bridge: CommandBridge? = null
            try {
                runtimeBridge.ensureNativeReady()
                bridge = commandFactory.create(Handler(currentGeneration), statusIntervalNanos)
                val accepted = synchronized(stateLock) {
                    if (shouldRun && generation == currentGeneration) {
                        activeBridge = bridge
                        true
                    } else {
                        false
                    }
                }
                if (!accepted) {
                    runCatching { bridge.close() }
                    return
                }
                bridge.connect()
                runCatching { bridge.setConnectionsObserved(connectionsObserved) }
                attempt = 0
                val reason = signal.await()
                if (reason != null) ifCurrent(currentGeneration) { recordIpcStreamError(reason) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ifCurrent(currentGeneration) {
                    recordIpcStreamError(error.message ?: error.javaClass.simpleName)
                }
            } finally {
                synchronized(stateLock) {
                    if (activeBridge === bridge) activeBridge = null
                    if (disconnectSignal === signal) disconnectSignal = null
                }
                if (bridge != null) {
                    runCatching { bridge.disconnect() }
                    runCatching { bridge.close() }
                }
            }
            var shouldRetry = false
            synchronized(stateLock) {
                if (shouldRun && currentGeneration == generation) {
                    _connection.value = CoreConnectionState.RECONNECTING
                    shouldRetry = true
                }
            }
            if (!shouldRetry) break
            val backoff = reconnectDelaysMs.getOrElse(attempt) { reconnectDelaysMs.lastOrNull() ?: 1000L }
            attempt++
            delay(backoff.coerceAtLeast(0L))
        }
    }

    /** Requests VPN permission when needed; never launches Android UI from this class. */
    fun vpnConsentIntent(): Intent? = runCatching { runtimeBridge.vpnConsentIntent() }.getOrNull()

    /**
     * Starts the foreground :bg VPN service. Returns false when system VPN
     * consent is still required; the caller launches [vpnConsentIntent] then
     * invokes this method again after RESULT_OK.
     */
    fun startCore(): Boolean {
        val consent = runCatching { runtimeBridge.vpnConsentIntent() }.getOrElse {
            _lastError.value = it.message ?: "VPN prepare failed"
            return false
        }
        if (consent != null) {
            _lastError.value = VPN_PERMISSION_REQUIRED
            return false
        }
        lastCoreTransitionAtNanos = System.nanoTime()
        clearTransientIpcError()
        _lastError.value = null
        scope.launch {
            try {
                runtimeBridge.ensureNativeReady()
                runtimeBridge.startCoreService()
            } catch (error: Throwable) {
                _lastError.value = error.message ?: error.javaClass.simpleName
            }
        }
        connect()
        return true
    }

    fun stopCore() {
        lastCoreTransitionAtNanos = null
        scope.launch {
            runCatching { runtimeBridge.stopCoreService() }
                .onFailure { _lastError.value = it.message ?: "stop core failed" }
        }
        disconnect()
    }

    /** Rebuilds running_config.json in :bg and asks CommandServer to hot-switch it. */
    fun reloadCore() {
        lastCoreTransitionAtNanos = System.nanoTime()
        // A fresh explicit reload supersedes an earlier transient cancellation notice.
        clearTransientIpcError()
        scope.launch {
            try {
                runtimeBridge.reloadCoreService()
            } catch (error: Throwable) {
                _lastError.value = error.message ?: error.javaClass.simpleName
            }
        }
    }

    fun setClashMode(mode: String) {
        val normalized = normalizeClashMode(mode, _clashModes.value.modes)
        launchCommand("setClashMode") { bridge ->
            bridge.setClashMode(normalized)
            _clashModes.value = _clashModes.value.copy(
                currentMode = normalized,
                modes = if (normalized in _clashModes.value.modes) _clashModes.value.modes else _clashModes.value.modes + normalized,
            )
            patchSharedSetting("ClashMode", JsonPrimitive(persistedClashMode(normalized)))
        }
    }

    /** Selects a node and mirrors selector/default memory into shared app_settings. */
    fun selectOutbound(groupTag: String, itemTag: String) {
        val group = _groups.value.firstOrNull { it.tag == groupTag }
        launchCommand("selectOutbound") { bridge ->
            bridge.selectOutbound(groupTag, itemTag)
            if (group == null || group.selectable) {
                persistSelectedNode(groupTag, itemTag)
                _groups.value = _groups.value.map { current ->
                    if (current.tag == groupTag) current.copy(selected = itemTag) else current
                }
            }
        }
    }

    fun urlTest(groupTag: String) {
        launchCommand("urlTest") { it.urlTest(groupTag) }
    }

    fun closeConnection(connectionId: String) {
        launchCommand("closeConnection") { it.closeConnection(connectionId) }
    }

    fun closeConnections() {
        launchCommand("closeConnections") { it.closeConnections() }
    }

    fun clearLogs() {
        logBuffer.clear()
        _logs.value = emptyList()
        launchCommand("clearLogs") { it.clearLogs() }
    }

    private fun launchCommand(name: String, block: (CommandBridge) -> Unit) {
        val bridge = synchronized(stateLock) { activeBridge }
        if (bridge == null || _connection.value != CoreConnectionState.CONNECTED) {
            setCommandError("$name: core IPC is not connected")
            return
        }
        scope.launch {
            try {
                block(bridge)
                synchronized(stateLock) {
                    // A successful command clears only an earlier command failure.
                    // External/VPN/core errors (reportExternalError, startCore,
                    // reloadCore, IPC stream errors) must stay visible.
                    val commandError = lastCommandError
                    if (commandError != null && _lastError.value == commandError) {
                        _lastError.value = null
                    }
                    lastCommandError = null
                }
            } catch (error: Throwable) {
                setCommandError("$name: ${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    private fun setCommandError(message: String) {
        synchronized(stateLock) {
            lastCommandError = message
            _lastError.value = message
        }
    }

    private fun patchSharedSetting(key: String, value: JsonElement) {
        try {
            settingsStore.patchSharedSettings(JsonObject(mapOf(key to value)))
        } catch (error: Exception) {
            _lastError.value = "settings: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    private fun persistSelectedNode(groupTag: String, itemTag: String) {
        val existing = (settingsStore.readSharedSettings()["LastSelectedNodes"] as? JsonObject)
            ?.entries.orEmpty()
        val updated = LinkedHashMap<String, JsonElement>()
        existing.forEach { (key, value) -> updated[key] = value }
        updated[groupTag] = JsonPrimitive(itemTag)
        patchSharedSetting("LastSelectedNodes", JsonObject(updated))
    }

    /**
     * Start subscriptions in onStart and disconnect in onStop, following a
     * LifecycleOwner (Activity/Fragment). StateFlow collectors can use the
     * flow's own lifecycle-aware collection in Phase 5 UI.
     */
    fun bindLifecycle(owner: LifecycleOwner) {
        val existing = synchronized(stateLock) { lifecycleObservers[owner] }
        if (existing != null) return
        val observer = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = connect()
            override fun onStop(owner: LifecycleOwner) = disconnect()
        }
        synchronized(stateLock) { lifecycleObservers[owner] = observer }
        owner.lifecycle.addObserver(observer)
    }

    fun unbindLifecycle(owner: LifecycleOwner) {
        val observer = synchronized(stateLock) { lifecycleObservers.remove(owner) }
        if (observer != null) owner.lifecycle.removeObserver(observer)
    }

    fun nativeVersion(): String = runtimeBridge.nativeVersion()

    /** Publishes a startup failure recorded by the isolated :bg process. */
    fun reportExternalError(message: String?) {
        if (!message.isNullOrBlank()) _lastError.value = message
    }

    override fun close() {
        val bridgeToClose: CommandBridge?
        synchronized(stateLock) {
            shouldRun = false
            generation++
            disconnectSignal?.complete(null)
            disconnectSignal = null
            reconnectJob?.cancel()
            reconnectJob = null
            bridgeToClose = activeBridge
            activeBridge = null
        }
        if (bridgeToClose != null) {
            // Native bridge teardown can block on the IPC socket; never run it
            // synchronously on the caller's (main) thread during teardown.
            teardownScope.launch {
                runCatching { bridgeToClose.disconnect() }
                runCatching { bridgeToClose.close() }
            }
        }
        lifecycleObservers.keys.toList().forEach(::unbindLifecycle)
        _connection.value = CoreConnectionState.DISCONNECTED
        scope.cancel()
    }

    companion object {
        private const val CORE_TRANSITION_TRANSIENT_WINDOW_NANOS: Long = 15_000_000_000L
        const val VPN_PERMISSION_REQUIRED: String = "VPN_PERMISSION_REQUIRED"
        const val DEFAULT_STATUS_INTERVAL_NANOS: Long = 1_000_000_000L
        val DEFAULT_RECONNECT_DELAYS_MS: List<Long> = listOf(250L, 500L, 1_000L, 2_000L, 4_000L)

        internal fun isTransientIpcCancelation(message: String): Boolean {
            val text = message.trim().lowercase(Locale.ROOT)
            if (text.isEmpty()) return false
            if ("context canceled" in text) return true
            if ("rpc error" in text && ("code = canceled" in text || "code=canceled" in text)) return true
            // During hot reload the core closes every CommandClient stream;
            // libbox surfaces that as "<name> stream recv: EOF" on each stream.
            if ("stream recv: eof" in text) return true
            return text == "canceled" || text == "eof"
        }
    }
}

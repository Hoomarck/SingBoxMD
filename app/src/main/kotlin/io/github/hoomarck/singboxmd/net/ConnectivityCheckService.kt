package io.github.hoomarck.singboxmd.net

import io.github.hoomarck.singboxmd.coresync.AndroidSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * One-shot exit-IP and three-site connectivity probe (direct/proxy × v4/v6).
 *
 * The service creates short-lived clients per check, closes every response as
 * soon as headers arrive, and releases connections/executors in a finally
 * block. There is no background timer, polling loop or persistent connection.
 */
class ConnectivityCheckService(
    private val coreDirectory: Path,
    private val directClientFactory: () -> OkHttpClient = { createClient(useProxy = false, mixedPort = null) },
    private val proxyClientFactory: (Int) -> OkHttpClient = { createClient(useProxy = true, mixedPort = it) },
    private val portProbe: suspend (Int) -> Boolean = ::probeLocalPort,
) : ConnectivityChecker {
    override suspend fun check(coreRunning: Boolean): ConnectivityResult {
        val endpoint = resolveProxyEndpoint(coreRunning)
        val directClient = directClientFactory()
        var proxyClient: OkHttpClient? = null
        try {
            proxyClient = if (endpoint.status == ProxyProbeStatus.AVAILABLE && endpoint.port != null) {
                proxyClientFactory(endpoint.port)
            } else {
                null
            }
            val activeProxyClient = proxyClient
            val latencyClient = activeProxyClient ?: directClient
            return coroutineScope {
                val directV4 = async { resolveChannelIp(directClient, DIRECT_V4_SOURCES, isV6 = false) }
                val directV6 = async { resolveChannelIp(directClient, DIRECT_V6_SOURCES, isV6 = true) }
                val proxyV4 = async {
                    if (activeProxyClient == null) null
                    else resolveChannelIp(activeProxyClient, PROXY_V4_SOURCES, isV6 = false)
                }
                val proxyV6 = async {
                    if (activeProxyClient == null) null
                    else resolveChannelIp(activeProxyClient, PROXY_V6_SOURCES, isV6 = true)
                }
                val latency = async { measureLatency(latencyClient) }
                val sites = latency.await()
                ConnectivityResult(
                    direct = ChannelIpResult(directV4.await(), directV6.await()),
                    proxy = ChannelIpResult(proxyV4.await(), proxyV6.await()),
                    googleMs = sites[0],
                    githubMs = sites[1],
                    cloudflareMs = sites[2],
                    proxyStatus = endpoint.status,
                )
            }
        } finally {
            releaseClient(directClient)
            proxyClient?.let(::releaseClient)
        }
    }

    private data class ProxyEndpoint(val status: ProxyProbeStatus, val port: Int?)

    private suspend fun resolveProxyEndpoint(coreRunning: Boolean): ProxyEndpoint {
        if (!coreRunning) return ProxyEndpoint(ProxyProbeStatus.CORE_STOPPED, null)
        val port = discoverLocalProxyPort() ?: return ProxyEndpoint(ProxyProbeStatus.LOCAL_PROXY_DISABLED, null)
        val reachable = runCatching { portProbe(port) }.getOrDefault(false)
        return ProxyEndpoint(
            status = if (reachable) ProxyProbeStatus.AVAILABLE else ProxyProbeStatus.PORT_UNREACHABLE,
            port = port,
        )
    }

    private fun discoverLocalProxyPort(): Int? {
        val configText = runCatching {
            val file = coreDirectory.resolve(RUNNING_CONFIG_FILE)
            if (!Files.isRegularFile(file)) null
            else String(Files.readAllBytes(file), StandardCharsets.UTF_8)
        }.getOrNull()
        val settings = runCatching { AndroidSettingsStore(coreDirectory).load(persistDefault = false) }.getOrNull()
        return ConnectivityParser.resolveLocalProxyPort(
            runningConfigText = configText,
            localProxyEnabled = settings?.localProxyEnabled ?: false,
            localProxyPort = settings?.localProxyPort ?: 0,
        )
    }

    private suspend fun resolveChannelIp(
        client: OkHttpClient,
        sources: List<String>,
        isV6: Boolean,
    ): ExitIpInfo? {
        for (url in sources) {
            currentCoroutineContext().ensureActive()
            val raw = try {
                val text = getString(client, url)
                ConnectivityParser.parsePayload(text, isV6)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (raw == null || raw.ip.isBlank()) continue
            if (raw.region.isNotBlank() || raw.isp.isNotBlank()) return raw
            val (region, isp) = tryGeoLookup(client, raw.ip, isV6)
            return ExitIpInfo(raw.ip, region, isp)
        }
        return null
    }

    private suspend fun tryGeoLookup(
        client: OkHttpClient,
        ip: String,
        isV6: Boolean,
    ): Pair<String, String> {
        val encoded = URLEncoder.encode(ip, "UTF-8").replace("+", "%20")
        val sources = if (isV6) {
            listOf(
                "http://ip-api.com/json/$encoded?lang=zh-CN",
                "https://ipwho.is/$encoded",
            )
        } else {
            listOf(
                "https://opendata.baidu.com/api.php?query=$encoded&co=&resource_id=6006&oe=utf8",
                "http://ip-api.com/json/$encoded?lang=zh-CN",
                "https://ipwho.is/$encoded",
            )
        }
        for (url in sources) {
            currentCoroutineContext().ensureActive()
            try {
                val text = getString(client, url)
                val geo = ConnectivityParser.parseGeoOnly(text) ?: continue
                if (geo.region.isNotBlank() || geo.isp.isNotBlank()) return geo.region to geo.isp
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Try the next GeoIP source; a pure IP is still useful.
            }
        }
        return "" to ""
    }

    private suspend fun measureLatency(client: OkHttpClient): LongArray = coroutineScope {
        LATENCY_TARGETS.map { url -> async { measureOne(client, url) } }.awaitAll().toLongArray()
    }

    private suspend fun measureOne(client: OkHttpClient, url: String): Long {
        return try {
            val started = System.nanoTime()
            val response = client.newCall(newRequest(url)).await()
            response.use { result ->
                val elapsedMs = (System.nanoTime() - started) / 1_000_000L
                result.body?.close()
                if (result.code in 200..499) elapsedMs else -1L
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            -1L
        }
    }

    private suspend fun getString(client: OkHttpClient, url: String): String {
        val response = client.newCall(newRequest(url)).await()
        response.use { result ->
            if (result.code !in 200..299) return ""
            return readResponseTextBounded(result)
        }
    }

    private fun newRequest(url: String): Request = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "*/*")
        .build()

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isCancelled) return
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isCancelled) {
                    response.close()
                    return
                }
                continuation.resume(response)
            }
        })
    }

    companion object {
        private const val RUNNING_CONFIG_FILE = "running_config.json"
        private const val USER_AGENT = "curl/8.5.0"
        internal const val MAX_RESPONSE_BYTES: Int = 64 * 1024
        private const val PORT_PROBE_TIMEOUT_MS = 700
        private const val CONNECT_TIMEOUT_SECONDS = 3L
        private const val CALL_TIMEOUT_SECONDS = 4L
        private const val READ_TIMEOUT_SECONDS = 4L

        private const val GOOGLE_URL = "https://www.gstatic.com/generate_204"
        private const val GITHUB_URL = "https://api.github.com"
        private const val CLOUDFLARE_URL = "https://cp.cloudflare.com/generate_204"

        private val LATENCY_TARGETS = listOf(GOOGLE_URL, GITHUB_URL, CLOUDFLARE_URL)

        private val DIRECT_V4_SOURCES = listOf(
            "https://myip.ipip.net",
            "http://ip.3322.net",
            "https://ddns.oray.com/checkip",
        )
        private val DIRECT_V6_SOURCES = listOf(
            "https://api6.ipify.org?format=json",
            "https://v6.ident.me/json",
            "https://ipv6.icanhazip.com",
        )
        private val PROXY_V4_SOURCES = listOf(
            "https://api-ipv4.ip.sb/geoip",
            "https://v4.ident.me/json",
            "https://api4.ipify.org?format=json",
            "https://ipinfo.io/json",
            "https://ipwho.is/",
        )
        private val PROXY_V6_SOURCES = listOf(
            "https://api-ipv6.ip.sb/geoip",
            "https://v6.ident.me/json",
            "https://api6.ipify.org?format=json",
            "https://ipwho.is/",
        )

        fun createClient(useProxy: Boolean, mixedPort: Int?): OkHttpClient {
            val builder = OkHttpClient.Builder()
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .followRedirects(true)
            if (useProxy && mixedPort != null && mixedPort in 1..65535) {
                builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", mixedPort)))
            } else {
                builder.proxy(Proxy.NO_PROXY)
            }
            return builder.build()
        }

        private fun releaseClient(client: OkHttpClient) {
            runCatching { client.dispatcher.cancelAll() }
            runCatching { client.connectionPool.evictAll() }
            runCatching { client.dispatcher.executorService.shutdown() }
        }

        private suspend fun probeLocalPort(port: Int): Boolean = withContext(Dispatchers.IO) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress("127.0.0.1", port), PORT_PROBE_TIMEOUT_MS)
                true
            } catch (_: Exception) {
                false
            } finally {
                runCatching { socket.close() }
            }
        }
    }
}

/** Reads an exit-IP/GeoIP response only up to a bounded size; never buffers unbounded input. */
internal fun readResponseTextBounded(
    response: Response,
    limit: Int = ConnectivityCheckService.MAX_RESPONSE_BYTES,
): String {
    val declared = response.header("Content-Length")?.trim()?.toLongOrNull()
    if (declared != null && declared > limit.toLong()) {
        throw IOException("连通性检测响应超过 $limit 字节上限")
    }
    val body = response.body ?: return ""
    return body.byteStream().use { stream ->
        val out = ByteArrayOutputStream(minOf(limit, 8192).coerceAtLeast(0))
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit.toLong()) throw IOException("连通性检测响应超过 $limit 字节上限")
            out.write(buffer, 0, read)
        }
        out.toByteArray().toString(StandardCharsets.UTF_8)
    }
}

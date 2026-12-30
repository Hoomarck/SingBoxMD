package io.github.hoomarck.singboxmd.coresync

import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** Default client for real network calls; only created on first use. */
internal object HttpClients {
    const val CONNECT_TIMEOUT_SECONDS: Long = 15L
    const val READ_TIMEOUT_SECONDS: Long = 30L
    const val WRITE_TIMEOUT_SECONDS: Long = 30L
    const val CALL_TIMEOUT_SECONDS: Long = 60L

    fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** Short-timeout client dedicated to rule-set downloads (separate from shared sync client). */
    fun ruleSetClient(httpProxy: Proxy? = null): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6L, TimeUnit.SECONDS)
        .readTimeout(10L, TimeUnit.SECONDS)
        .writeTimeout(10L, TimeUnit.SECONDS)
        .callTimeout(20L, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .apply { if (httpProxy != null) proxy(httpProxy) }
        .build()

    fun httpProxy(port: Int): Proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
}

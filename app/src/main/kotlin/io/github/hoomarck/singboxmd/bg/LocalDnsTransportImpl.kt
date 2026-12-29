package io.github.hoomarck.singboxmd.bg

import android.net.DnsResolver
import android.os.CancellationSignal
import android.system.ErrnoException
import android.system.OsConstants
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.Func
import io.nekohasekai.libbox.LocalDNSTransport
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Bounded daemon pool shared by all DnsResolver queries of one core session.
 * Core threads time out when idle; saturation beyond the queue runs in the
 * caller instead of creating unbounded threads.
 */
internal class BoundedDnsExecutor(
    corePoolSize: Int = DEFAULT_CORE_POOL_SIZE,
    maximumPoolSize: Int = DEFAULT_MAX_POOL_SIZE,
    keepAliveSeconds: Long = DEFAULT_KEEP_ALIVE_SECONDS,
    queueCapacity: Int = DEFAULT_QUEUE_CAPACITY,
) : Executor, AutoCloseable {
    private val threadNumber = AtomicInteger(1)
    internal val executor: ThreadPoolExecutor = ThreadPoolExecutor(
        corePoolSize,
        maximumPoolSize,
        keepAliveSeconds,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(queueCapacity),
        ThreadFactory { runnable ->
            Thread(runnable, "singboxmd-dns-${threadNumber.getAndIncrement()}").apply { isDaemon = true }
        },
        ThreadPoolExecutor.CallerRunsPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    override fun execute(command: Runnable) = executor.execute(command)

    /** Idempotent shutdown; safe to call from onDestroy / PlatformInterfaceImpl.close. */
    override fun close() {
        if (!executor.isShutdown) executor.shutdownNow()
    }

    companion object {
        const val DEFAULT_CORE_POOL_SIZE: Int = 4
        const val DEFAULT_MAX_POOL_SIZE: Int = 16
        const val DEFAULT_KEEP_ALIVE_SECONDS: Long = 30L
        const val DEFAULT_QUEUE_CAPACITY: Int = 256
    }
}

/**
 * LocalDNSTransport backed by Android 10+ DnsResolver rawQuery/query on the
 * underlying (non-VPN) default network. Native callbacks are synchronous calls
 * into the supplied ExchangeContext, completed before this method returns.
 */
class LocalDnsTransportImpl(
    private val monitor: DefaultInterfaceMonitor,
) : LocalDNSTransport, AutoCloseable {
    private val dnsExecutor = BoundedDnsExecutor()

    override fun raw(): Boolean = true

    override fun exchange(ctx: ExchangeContext, message: ByteArray) {
        val network = monitor.currentNetwork()
        if (network == null) {
            ctx.errnoCode(OsConstants.ENETUNREACH)
            return
        }
        val finished = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val latch = CountDownLatch(1)
        val signal = CancellationSignal()
        val executor = dnsExecutor
        ctx.onCancel(Func {
            signal.cancel()
            if (finished.compareAndSet(false, true)) latch.countDown()
        })
        val callback = object : DnsResolver.Callback<ByteArray> {
            override fun onAnswer(answer: ByteArray, rcode: Int) {
                if (!finished.compareAndSet(false, true)) return
                try {
                    if (rcode == 0) ctx.rawSuccess(answer) else ctx.errorCode(rcode)
                } catch (error: Throwable) {
                    failure.set(error)
                } finally {
                    latch.countDown()
                }
            }

            override fun onError(error: DnsResolver.DnsException) {
                if (!finished.compareAndSet(false, true)) return
                try {
                    val cause = error.cause
                    if (cause is ErrnoException) ctx.errnoCode(cause.errno) else failure.set(error)
                } catch (callbackError: Throwable) {
                    failure.set(callbackError)
                } finally {
                    latch.countDown()
                }
            }
        }
        try {
            DnsResolver.getInstance().rawQuery(
                network,
                message,
                DnsResolver.FLAG_NO_RETRY,
                executor,
                signal,
                callback,
            )
            if (!latch.await(QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                signal.cancel()
                if (finished.compareAndSet(false, true)) ctx.errnoCode(OsConstants.ETIMEDOUT)
            }
        } catch (error: Throwable) {
            if (finished.compareAndSet(false, true)) {
                if (error is ErrnoException) ctx.errnoCode(error.errno) else ctx.errnoCode(OsConstants.EIO)
            }
            failure.compareAndSet(null, error)
        }
        failure.get()?.let { throw it }
    }

    override fun lookup(ctx: ExchangeContext, network: String, domain: String) {
        val defaultNetwork = monitor.currentNetwork()
        if (defaultNetwork == null) {
            ctx.errnoCode(OsConstants.ENETUNREACH)
            return
        }
        val finished = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val latch = CountDownLatch(1)
        val signal = CancellationSignal()
        val executor = dnsExecutor
        ctx.onCancel(Func {
            signal.cancel()
            if (finished.compareAndSet(false, true)) latch.countDown()
        })
        val callback = object : DnsResolver.Callback<Collection<InetAddress>> {
            override fun onAnswer(answer: Collection<InetAddress>, rcode: Int) {
                if (!finished.compareAndSet(false, true)) return
                try {
                    if (rcode == 0) {
                        @Suppress("UNCHECKED_CAST")
                        val addresses = (answer as Collection<InetAddress?>)
                            .mapNotNull { it?.hostAddress }
                            .joinToString("\n")
                        ctx.success(addresses)
                    } else {
                        ctx.errorCode(rcode)
                    }
                } catch (error: Throwable) {
                    failure.set(error)
                } finally {
                    latch.countDown()
                }
            }

            override fun onError(error: DnsResolver.DnsException) {
                if (!finished.compareAndSet(false, true)) return
                try {
                    val cause = error.cause
                    if (cause is ErrnoException) ctx.errnoCode(cause.errno) else failure.set(error)
                } catch (callbackError: Throwable) {
                    failure.set(callbackError)
                } finally {
                    latch.countDown()
                }
            }
        }
        try {
            val type = when {
                network.endsWith("4") -> DnsResolver.TYPE_A
                network.endsWith("6") -> DnsResolver.TYPE_AAAA
                else -> null
            }
            val resolver = DnsResolver.getInstance()
            if (type != null) {
                resolver.query(defaultNetwork, domain, type, DnsResolver.FLAG_NO_RETRY, executor, signal, callback)
            } else {
                resolver.query(defaultNetwork, domain, DnsResolver.FLAG_NO_RETRY, executor, signal, callback)
            }
            if (!latch.await(QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                signal.cancel()
                if (finished.compareAndSet(false, true)) ctx.errnoCode(OsConstants.ETIMEDOUT)
            }
        } catch (error: Throwable) {
            if (finished.compareAndSet(false, true)) {
                if (error is ErrnoException) ctx.errnoCode(error.errno) else ctx.errnoCode(OsConstants.EIO)
            }
            failure.compareAndSet(null, error)
        }
        failure.get()?.let { throw it }
    }

    override fun close() {
        dnsExecutor.close()
    }

    private companion object {
        const val QUERY_TIMEOUT_SECONDS: Long = 30L
    }
}

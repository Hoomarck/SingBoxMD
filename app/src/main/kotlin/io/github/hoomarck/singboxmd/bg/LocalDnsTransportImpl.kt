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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * LocalDNSTransport backed by Android 10+ DnsResolver rawQuery/query on the
 * underlying (non-VPN) default network. Native callbacks are synchronous calls
 * into the supplied ExchangeContext, completed before this method returns.
 */
class LocalDnsTransportImpl(
    private val monitor: DefaultInterfaceMonitor,
) : LocalDNSTransport {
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
        val executor = newExecutor("singboxmd-dns-raw")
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
        } finally {
            executor.shutdownNow()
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
        val executor = newExecutor("singboxmd-dns-lookup")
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
        } finally {
            executor.shutdownNow()
        }
        failure.get()?.let { throw it }
    }

    private fun newExecutor(name: String) = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, name).apply { isDaemon = true }
    }

    private companion object {
        const val QUERY_TIMEOUT_SECONDS: Long = 30L
    }
}

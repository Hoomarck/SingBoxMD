package io.github.hoomarck.singboxmd.bg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LocalDnsExecutorTest {
    @Test
    fun boundedExecutor_reusesPoolDaemonThreadsAndCloseIsIdempotent() {
        val pool = BoundedDnsExecutor()
        val firstThreads = ConcurrentHashMap.newKeySet<Thread>()
        val started = CountDownLatch(4)
        val gate = CountDownLatch(1)
        repeat(4) {
            pool.execute {
                firstThreads.add(Thread.currentThread())
                started.countDown()
                gate.await(2, TimeUnit.SECONDS)
            }
        }
        assertTrue("four concurrent queries should start promptly", started.await(2, TimeUnit.SECONDS))
        assertTrue(firstThreads.all { it.isDaemon })
        assertTrue(firstThreads.all { it.name.startsWith("singboxmd-dns-") })
        gate.countDown()

        val reusedThreads = ConcurrentHashMap.newKeySet<Thread>()
        val completed = CountDownLatch(12)
        repeat(12) {
            pool.execute {
                reusedThreads.add(Thread.currentThread())
                completed.countDown()
            }
        }
        assertTrue("subsequent queries should complete", completed.await(3, TimeUnit.SECONDS))
        assertTrue(reusedThreads.all { it.isDaemon })
        assertTrue(reusedThreads.all { it.name.startsWith("singboxmd-dns-") })
        assertTrue("sequential work must reuse the existing pool", reusedThreads.any { it in firstThreads })
        assertEquals(4, pool.executor.corePoolSize)
        assertEquals(16, pool.executor.maximumPoolSize)
        assertTrue(pool.executor.queue.remainingCapacity() <= 256)
        assertTrue(pool.executor.allowsCoreThreadTimeOut())

        pool.close()
        pool.close()
        assertTrue("close() must be idempotent", pool.executor.isShutdown)
    }
}

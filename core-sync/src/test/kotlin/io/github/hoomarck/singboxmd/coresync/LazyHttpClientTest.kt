package io.github.hoomarck.singboxmd.coresync

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger

class LazyHttpClientTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun localOnlyProfileOperations_doNotCreateDefaultHttpClient() {
        val root = temporaryFolder.newFolder("lazy-profile").toPath()
        val manager = ProfileManager(root)
        assertFalse(manager.isHttpClientInitialized)
        manager.load()
        val item = manager.importLocalText("""{"outbounds":[{"type":"socks","tag":"节点 01"}]}""")
        manager.findById(item.id)
        manager.readProfileConfig(item)
        assertFalse("local profile operations must not materialize OkHttpClient", manager.isHttpClientInitialized)
    }

    @Test
    fun localOnlyRuleSetScan_doesNotCreateDefaultHttpClient() {
        val root = temporaryFolder.newFolder("lazy-rulesets").toPath()
        val config = writeFile(
            root,
            "config.json",
            """{"route":{"rule_set":[{"tag":"gs","type":"local","format":"source","path":"../rulesets/geosite_example.json"}]}}""",
        )
        val manager = RuleSetManager(root)
        assertFalse(manager.isHttpClientInitialized)
        val scanned = manager.scan(activeConfigPath = config)
        assertTrue(scanned.isNotEmpty())
        manager.countPendingRuleSets()
        assertFalse("rule-set scanning must not materialize OkHttpClient", manager.isHttpClientInitialized)
    }

    @Test
    fun localOnlySyncStateAndBackup_doNotCreateDefaultHttpClient() {
        val root = temporaryFolder.newFolder("lazy-backup").toPath()
        val manager = BackupRestoreManager(root)
        assertFalse(manager.isHttpClientInitialized)
        manager.loadSyncState()
        val zip = manager.createBackup()
        assertTrue(zip.isNotEmpty())
        manager.restore(zipBytes = zip)
        assertFalse("local backup work must not materialize OkHttpClient", manager.isHttpClientInitialized)
    }

    @Test
    fun injectedClient_isUsedAsIs_andNotReplacedByADefaultClient() {
        val server = MockWebServer()
        server.start()
        try {
            val hits = AtomicInteger()
            val injected = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    hits.incrementAndGet()
                    chain.proceed(chain.request())
                }
                .build()
            val root = temporaryFolder.newFolder("injected-client").toPath()
            val manager = ProfileManager(root, injected)
            assertFalse(manager.isHttpClientInitialized)
            manager.load()
            assertFalse(manager.isHttpClientInitialized)
            assertEquals(0, hits.get())

            server.enqueue(MockResponse(200, body = """{"outbounds":[{"type":"socks","tag":"节点 01"}]}"""))
            val item = manager.importOnline("示例订阅", server.url("/sub/injected").toString(), 60)
            assertEquals(1, hits.get())
            assertTrue(manager.isHttpClientInitialized)
            assertEquals(1, item.nodeCount)
        } finally {
            server.close()
        }
    }
}

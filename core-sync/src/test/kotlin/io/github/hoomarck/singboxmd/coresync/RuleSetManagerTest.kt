package io.github.hoomarck.singboxmd.coresync

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.time.Instant
import java.util.Collections

class RuleSetManagerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val client = OkHttpClient()
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(ArrayList())

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stopServer() {
        server.close()
    }

    private fun template(): String = server.url("/").toString() + "geo/{category}/{short}.json"

    private fun route(handler: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return handler(request)
            }
        }
    }

    private fun manager(root: Path): RuleSetManager =
        RuleSetManager(root, client = client, defaultBaseUrl = template())

    @Test
    fun scan_readsSubscriptionAndJsoncMixins_findsMissing_andMarksQueued() {
        val root = temporaryFolder.newFolder("scan").toPath()
        writeFile(
            root,
            "config.json",
            """
            {"route":{"rule_set":[
              {"tag":"gs","type":"local","format":"source","path":"../rulesets/geosite_example.json"},
              {"tag":"custom","type":"local","path":"C:\\rulesets\\direct.json"},
              {"tag":"remote","type":"remote","url":"https://rules.example.invalid/r.srs"},
              {"tag":"empty","type":"local","path":""}
            ]}}
            """.trimIndent(),
        )
        writeFile(
            root,
            "mixin_pre.json",
            """
            {
              // pre mixin is JSONC
              "route":{"rule_set":[
                {"tag":"proxy","type":"local","path":"../rulesets/proxy.json"},
                {"tag":"dup","type":"local","path":"../rulesets/DIRECT.JSON"}
              ]},
            }
            """.trimIndent(),
        )
        writeFile(
            root,
            "mixin_post.json",
            """{"route":{"rule_set":[{"tag":"ip","format":"source","path":"../rulesets/geoip_example.json"}]}}""",
        )
        writeFile(root, "rulesets/.pending/geosite_example.srs", sampleSrs(1))
        writeFile(root, "running_config.json", """{"route":{"rule_set":[{"type":"local","path":"../rulesets/ignored.json"}]}}""")
        val scan = manager(root).scan(activeConfigPath = root.resolve("config.json"), includeRunningConfig = false)
        assertEquals(
            listOf("geosite_example.json", "direct.json", "proxy.json", "geoip_example.json"),
            scan.map { it.fileName },
        )
        assertEquals(
            listOf(RuleSetStatus.PENDING, RuleSetStatus.MISSING, RuleSetStatus.MISSING, RuleSetStatus.MISSING),
            scan.map { it.status },
        )
        assertEquals(listOf(true, false, false, true), scan.map { it.isUpdatable })
        assertEquals(listOf("geosite", "custom", "custom", "geoip"), scan.map { it.category })
        assertEquals(0L, scan.first { it.fileName == "geosite_example.json" }.sizeBytes)
        assertEquals("${server.url("/")}geo/geosite/example.json", scan.first().remoteUrl)
    }

    @Test
    fun managedRuleSet_prefersDownloadingSrsBinary_andCommitsToActiveWhenStopped() {
        val srs = sampleSrs(7)
        route { request ->
            when (request.target) {
                "/geo/geosite/example.srs" -> MockResponse(200, body = srs.decodeToString())
                else -> MockResponse(404)
            }
        }
        val root = temporaryFolder.newFolder("prefer-srs").toPath()
        val manager = manager(root)
        val result = manager.acquireRuleSet("geosite_example.json")
        assertEquals(RuleSetOutcome.DOWNLOADED, result.outcome)
        assertEquals(RuleSetFormat.BINARY, result.format)
        assertFalse(result.fallbackToJson)
        assertEquals(root.resolve("rulesets/geosite_example.srs").toAbsolutePath().normalize(), result.destination)
        assertArrayEquals(srs, Files.readAllBytes(result.destination!!))
        assertFalse(Files.exists(root.resolve("rulesets/geosite_example.json")))
        assertFalse(Files.exists(root.resolve("rulesets/.pending")))
        assertEquals(listOf("/geo/geosite/example.srs"), requests.map { it.target })
        assertEquals(RuleSetManager.RULE_SET_USER_AGENT, requests.single().headers["User-Agent"])
    }

    @Test
    fun srs404_fallsBackToJson_andCustomRuleSetsStayJsonWithoutNetwork() {
        route { request ->
            when (request.target) {
                "/geo/geoip/example.srs" -> MockResponse(404, body = "not found")
                "/geo/geoip/example.json" -> MockResponse(
                    200,
                    headers = headersOfPairs("Content-Type" to "application/json"),
                    body = VALID_SOURCE_RULES,
                )
                else -> MockResponse(418)
            }
        }
        val root = temporaryFolder.newFolder("fallback").toPath()
        val customSource = """{"version":1,"rules":[{"domain":["intranet.example"]}]}"""
        writeFile(root, "rulesets/direct.json", customSource)
        writeFile(root, "rulesets/direct.srs", sampleSrs(9)) // decoy; custom JSON must win
        val manager = manager(root)

        val direct = manager.acquireRuleSet("direct.json", force = true)
        assertEquals(RuleSetOutcome.PRESENT, direct.outcome)
        assertEquals(RuleSetFormat.SOURCE, direct.format)
        assertFalse(direct.fallbackToJson)
        assertEquals(root.resolve("rulesets/direct.json").toAbsolutePath().normalize(), direct.destination)
        assertEquals(customSource, readUtf8(direct.destination!!))
        val customProxy = manager.acquireRuleSet("proxy.json", force = true)
        assertEquals(RuleSetOutcome.CUSTOM, customProxy.outcome)
        assertNull(customProxy.destination)
        assertTrue("custom files must not touch the network", requests.isEmpty())

        val geoip = manager.acquireRuleSet("geoip_example.json")
        assertEquals(RuleSetOutcome.DOWNLOADED, geoip.outcome)
        assertEquals(RuleSetFormat.SOURCE, geoip.format)
        assertTrue(geoip.fallbackToJson)
        assertEquals(root.resolve("rulesets/geoip_example.json").toAbsolutePath().normalize(), geoip.destination)
        assertEquals(VALID_SOURCE_RULES, readUtf8(geoip.destination!!))
        assertEquals(listOf("/geo/geoip/example.srs", "/geo/geoip/example.json"), requests.map { it.target })
    }

    @Test
    fun pendingQueue_leavesActiveUntouchedWhileRunning_thenAtomicallyPromotesOnStoppedReload() {
        val oldSrs = sampleSrs(1)
        val newSrs = sampleSrs(2)
        route { request ->
            when (request.target) {
                "/geo/geosite/example.srs" -> MockResponse(200, body = newSrs.decodeToString())
                "/geo/geoip/example.srs" -> MockResponse(404)
                "/geo/geoip/example.json" -> MockResponse(200, body = VALID_SOURCE_RULES)
                else -> MockResponse(404)
            }
        }
        val root = temporaryFolder.newFolder("pending").toPath()
        val rulesDir = root.resolve("rulesets")
        writeFile(root, "rulesets/geosite_example.srs", oldSrs)
        writeFile(root, "rulesets/geoip_example.srs", oldSrs)
        val manager = manager(root)

        val srsResult = manager.acquireRuleSet("geosite_example.srs", coreRunning = true, force = true)
        assertEquals(RuleSetOutcome.PENDING, srsResult.outcome)
        assertEquals(RuleSetFormat.BINARY, srsResult.format)
        assertEquals(manager.pendingDirectory.resolve("geosite_example.srs").toAbsolutePath().normalize(), srsResult.destination)
        assertArrayEquals(oldSrs, Files.readAllBytes(rulesDir.resolve("geosite_example.srs")))
        assertArrayEquals(newSrs, Files.readAllBytes(manager.pendingDirectory.resolve("geosite_example.srs")))

        val jsonResult = manager.acquireRuleSet("geoip_example.json", coreRunning = true, force = true)
        assertEquals(RuleSetOutcome.PENDING, jsonResult.outcome)
        assertEquals(RuleSetFormat.SOURCE, jsonResult.format)
        assertTrue(jsonResult.fallbackToJson)
        assertEquals(manager.pendingDirectory.resolve("geoip_example.json").toAbsolutePath().normalize(), jsonResult.destination)
        assertArrayEquals(oldSrs, Files.readAllBytes(rulesDir.resolve("geoip_example.srs")))
        assertFalse(Files.exists(rulesDir.resolve("geoip_example.json")))
        assertArrayEquals(VALID_SOURCE_RULES.toByteArray(), Files.readAllBytes(jsonResult.destination!!))
        assertEquals(2, manager.countPendingRuleSets())
        assertEquals(listOf(RuleSetStatus.PENDING, RuleSetStatus.PENDING), manager.scan().map { it.status })

        assertEquals(2, manager.applyPending())
        assertArrayEquals(newSrs, Files.readAllBytes(rulesDir.resolve("geosite_example.srs")))
        assertEquals(VALID_SOURCE_RULES, readUtf8(rulesDir.resolve("geoip_example.json")))
        assertFalse("JSON fallback supersedes stale active SRS", Files.exists(rulesDir.resolve("geoip_example.srs")))
        assertFalse(Files.exists(manager.pendingDirectory))
        assertEquals(0, manager.countPendingRuleSets())
        assertFalse(Files.newDirectoryStream(rulesDir).use { stream -> stream.any { it.fileName.toString().endsWith(".tmp") } })
    }

    @Test
    fun srsRecovery_replacesFallbackJson_andScanReportsOnlyCanonicalBinary() {
        val srs = sampleSrs(6)
        route { request ->
            when (request.target) {
                "/geo/geosite/example.srs" -> MockResponse(200, body = srs.decodeToString())
                else -> MockResponse(404)
            }
        }
        val root = temporaryFolder.newFolder("srs-recovery").toPath()
        writeFile(root, "rulesets/geosite_example.json", VALID_SOURCE_RULES)
        val manager = manager(root)
        assertEquals(listOf("geosite_example.json"), manager.scan().map { it.fileName })
        val result = manager.acquireRuleSet("geosite_example.json", force = true)
        assertEquals(RuleSetOutcome.DOWNLOADED, result.outcome)
        assertEquals(RuleSetFormat.BINARY, result.format)
        assertArrayEquals(srs, Files.readAllBytes(root.resolve("rulesets/geosite_example.srs")))
        assertFalse("stale fallback JSON must not shadow recovered SRS", Files.exists(root.resolve("rulesets/geosite_example.json")))
        val scanAfter = manager.scan()
        assertEquals(listOf("geosite_example.srs"), scanAfter.map { it.fileName })
        assertEquals(RuleSetStatus.READY, scanAfter.single().status)
        assertEquals("geosite", scanAfter.single().category)
    }

    @Test
    fun pendingQueue_newerJsonFallbackSupersedesQueuedSrs_andNewSrsSupersedesQueuedJson() {
        var srsAvailable = true
        route { request ->
            val target = request.target
            when {
                target.endsWith(".srs") && srsAvailable -> {
                    val marker = if (target.contains("/geoip/")) 11 else 10
                    MockResponse(200, body = sampleSrs(marker).decodeToString())
                }
                target.endsWith(".json") -> MockResponse(200, body = VALID_SOURCE_RULES)
                else -> MockResponse(404)
            }
        }
        val root = temporaryFolder.newFolder("pending-supersede").toPath()
        val manager = manager(root)

        // First queue binary, then a newer fallback JSON for the same managed stem.
        val firstSrs = manager.acquireRuleSet("geosite_example.json", coreRunning = true)
        assertEquals(RuleSetOutcome.PENDING, firstSrs.outcome)
        assertTrue(Files.exists(root.resolve("rulesets/.pending/geosite_example.srs")))
        // Non-force repair must reuse the already-queued file instead of re-downloading.
        val reuseQueued = manager.acquireRuleSet("geosite_example.json", coreRunning = true)
        assertEquals(RuleSetOutcome.PENDING, reuseQueued.outcome)
        assertEquals(RuleSetFormat.BINARY, reuseQueued.format)
        assertEquals(manager.pendingDirectory.resolve("geosite_example.srs").toAbsolutePath().normalize(), reuseQueued.destination)
        srsAvailable = false
        // Explicit force update refreshes/replaces the queued representation.
        val newerJson = manager.acquireRuleSet("geosite_example.json", coreRunning = true, force = true)
        assertEquals(RuleSetOutcome.PENDING, newerJson.outcome)
        assertEquals(RuleSetFormat.SOURCE, newerJson.format)
        assertEquals(listOf("geosite_example.json"), Files.newDirectoryStream(root.resolve("rulesets/.pending")).use { it.map { p -> p.fileName.toString() }.sorted() })
        assertEquals(1, manager.applyPending())
        assertEquals(VALID_SOURCE_RULES, readUtf8(root.resolve("rulesets/geosite_example.json")))
        assertFalse(Files.exists(root.resolve("rulesets/geosite_example.srs")))

        // Then queue source JSON, followed by a newer successfully recovered SRS.
        val queuedJson = manager.acquireRuleSet("geoip_example.json", coreRunning = true)
        assertEquals(RuleSetFormat.SOURCE, queuedJson.format)
        assertEquals(RuleSetFormat.SOURCE, manager.acquireRuleSet("geoip_example.json", coreRunning = true, force = true).format)
        srsAvailable = true
        val newerSrs = manager.acquireRuleSet("geoip_example.json", coreRunning = true, force = true)
        assertEquals(RuleSetOutcome.PENDING, newerSrs.outcome)
        assertEquals(RuleSetFormat.BINARY, newerSrs.format)
        assertEquals(listOf("geoip_example.srs"), Files.newDirectoryStream(root.resolve("rulesets/.pending")).use { it.map { p -> p.fileName.toString() }.sorted() })
        assertEquals(1, manager.applyPending())
        assertArrayEquals(sampleSrs(11), Files.readAllBytes(root.resolve("rulesets/geoip_example.srs")))
        assertFalse(Files.exists(root.resolve("rulesets/geoip_example.json")))
        assertFalse(Files.exists(root.resolve("rulesets/.pending")))
    }

    @Test
    fun applyPending_resolvesPreexistingDuplicateFormatsByNewestQueueTimestamp_andRemovesLoser() {
        val root = temporaryFolder.newFolder("legacy-pending-duplicates").toPath()
        val manager = manager(root)
        // JSON is newer: it must win even though lexical order would place .json first anyway.
        writeFile(root, "rulesets/.pending/geosite_jsonwins.srs", sampleSrs(20))
        writeFile(root, "rulesets/.pending/geosite_jsonwins.json", VALID_SOURCE_RULES)
        Files.setLastModifiedTime(root.resolve("rulesets/.pending/geosite_jsonwins.srs"), FileTime.from(Instant.parse("2026-12-21T10:00:00Z")))
        Files.setLastModifiedTime(root.resolve("rulesets/.pending/geosite_jsonwins.json"), FileTime.from(Instant.parse("2026-12-21T10:01:00Z")))
        // SRS is newer: it must beat JSON even though .json sorts first by name.
        writeFile(root, "rulesets/.pending/geoip_srswins.json", VALID_SOURCE_RULES)
        writeFile(root, "rulesets/.pending/geoip_srswins.srs", sampleSrs(21))
        Files.setLastModifiedTime(root.resolve("rulesets/.pending/geoip_srswins.json"), FileTime.from(Instant.parse("2026-12-21T10:00:00Z")))
        Files.setLastModifiedTime(root.resolve("rulesets/.pending/geoip_srswins.srs"), FileTime.from(Instant.parse("2026-12-21T10:02:00Z")))

        assertEquals(2, manager.applyPending())
        assertEquals(VALID_SOURCE_RULES, readUtf8(root.resolve("rulesets/geosite_jsonwins.json")))
        assertFalse(Files.exists(root.resolve("rulesets/geosite_jsonwins.srs")))
        assertArrayEquals(sampleSrs(21), Files.readAllBytes(root.resolve("rulesets/geoip_srswins.srs")))
        assertFalse(Files.exists(root.resolve("rulesets/geoip_srswins.json")))
        assertFalse(Files.exists(root.resolve("rulesets/.pending")))
    }

    @Test
    fun applyPending_dropsInvalidQueuedPayload_andStillPromotesValidOnes() {
        val root = temporaryFolder.newFolder("invalid-pending").toPath()
        val manager = manager(root)
        writeFile(root, "rulesets/.pending/geosite_bad.srs", "not-an-srs")
        val good = sampleSrs(4)
        writeFile(root, "rulesets/.pending/geosite_good.srs", good)
        assertEquals(1, manager.applyPending())
        assertArrayEquals(good, Files.readAllBytes(root.resolve("rulesets/geosite_good.srs")))
        assertFalse(Files.exists(root.resolve("rulesets/.pending")))
    }

    @Test
    fun defaultSource_srsTimeout_fallsBackToJsdelivrSrs() {
        val srs = sampleSrs(31)
        val seen = ArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen.add(request.url.toString())
            when (request.url.host) {
                "raw.githubusercontent.com" -> throw SocketTimeoutException("simulated direct timeout")
                "fastly.jsdelivr.net" -> {
                    assertEquals(
                        "/gh/MetaCubeX/meta-rules-dat@sing/geo/geosite/example.srs",
                        request.url.encodedPath,
                    )
                    syntheticResponse(request, 200, srs)
                }
                else -> throw AssertionError("Unexpected host: ${request.url}")
            }
        }.build()
        val root = temporaryFolder.newFolder("jsdelivr-srs").toPath()
        val manager = RuleSetManager(root, client = client)

        val result = manager.acquireRuleSet("geosite_example.json")
        assertEquals(RuleSetOutcome.DOWNLOADED, result.outcome)
        assertEquals(RuleSetFormat.BINARY, result.format)
        assertFalse(result.fallbackToJson)
        assertArrayEquals(srs, Files.readAllBytes(result.destination!!))
        assertEquals(
            listOf(
                "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/example.srs",
                "https://fastly.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@sing/geo/geosite/example.srs",
            ),
            seen,
        )
    }

    @Test
    fun defaultSource_whenBothSrsAttemptsFail_fallsBackToJsdelivrJson() {
        val seen = ArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen.add(request.url.toString())
            when (request.url.host) {
                "raw.githubusercontent.com" ->
                    throw if (request.url.encodedPath.endsWith(".srs")) {
                        ConnectException("simulated direct connection failure")
                    } else {
                        SocketTimeoutException("simulated direct json timeout")
                    }
                "fastly.jsdelivr.net" -> {
                    if (request.url.encodedPath.endsWith(".srs")) {
                        syntheticResponse(request, 404, "not found".toByteArray())
                    } else {
                        assertEquals(
                            "/gh/MetaCubeX/meta-rules-dat@sing/geo/geosite/example.json",
                            request.url.encodedPath,
                        )
                        syntheticResponse(request, 200, VALID_SOURCE_RULES.toByteArray())
                    }
                }
                else -> throw AssertionError("Unexpected host: ${request.url}")
            }
        }.build()
        val root = temporaryFolder.newFolder("jsdelivr-json").toPath()
        val manager = RuleSetManager(root, client = client)

        val result = manager.acquireRuleSet("geosite_example.json")
        assertEquals(RuleSetOutcome.DOWNLOADED, result.outcome)
        assertEquals(RuleSetFormat.SOURCE, result.format)
        assertTrue(result.fallbackToJson)
        assertEquals(VALID_SOURCE_RULES, readUtf8(result.destination!!))
        assertEquals(
            listOf(
                "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/example.srs",
                "https://fastly.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@sing/geo/geosite/example.srs",
                "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/example.json",
                "https://fastly.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@sing/geo/geosite/example.json",
            ),
            seen,
        )
    }

    @Test
    fun mirror_fallsBackOn429And503_andSucceedsFromMirror() {
        for (directCode in listOf(429, 503)) {
            val srs = sampleSrs(41 + directCode % 10)
            val seen = ArrayList<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                seen.add(request.url.toString())
                when (request.url.host) {
                    "raw.githubusercontent.com" -> syntheticResponse(request, directCode, "rate limited".toByteArray())
                    "fastly.jsdelivr.net" -> {
                        assertEquals(
                            "/gh/MetaCubeX/meta-rules-dat@sing/geo/geosite/example.srs",
                            request.url.encodedPath,
                        )
                        syntheticResponse(request, 200, srs)
                    }
                    else -> throw AssertionError("Unexpected host: " + request.url)
                }
            }.build()
            val root = temporaryFolder.newFolder("jsdelivr-http-$directCode").toPath()
            val result = RuleSetManager(root, client = client).acquireRuleSet("geosite_example.json")
            assertEquals("HTTP $directCode should fall back to the mirror", RuleSetOutcome.DOWNLOADED, result.outcome)
            assertEquals(RuleSetFormat.BINARY, result.format)
            assertArrayEquals(srs, Files.readAllBytes(result.destination!!))
            assertEquals(
                listOf(
                    "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/example.srs",
                    "https://fastly.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@sing/geo/geosite/example.srs",
                ),
                seen,
            )
        }
    }

    @Test
    fun direct404_doesNotUseMirror_andFallsBackToJson() {
        val seen = ArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen.add(request.url.toString())
            when {
                request.url.host == "fastly.jsdelivr.net" -> throw AssertionError("404 must not use mirror")
                request.url.encodedPath.endsWith(".srs") -> syntheticResponse(request, 404, "not found".toByteArray())
                else -> syntheticResponse(request, 200, VALID_SOURCE_RULES.toByteArray())
            }
        }.build()
        val root = temporaryFolder.newFolder("direct-404-json").toPath()
        val result = RuleSetManager(root, client = client).acquireRuleSet("geosite_example.json")
        assertEquals(RuleSetOutcome.DOWNLOADED, result.outcome)
        assertEquals(RuleSetFormat.SOURCE, result.format)
        assertTrue(result.fallbackToJson)
        assertEquals(
            listOf(
                "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/example.srs",
                "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/example.json",
            ),
            seen,
        )
    }

    @Test
    fun mirror_isNeverUsedForCustomRuleSetTemplates() {
        val customSeen = ArrayList<String>()
        val customClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            customSeen.add(request.url.toString())
            throw ConnectException("simulated custom source connection failure")
        }.build()
        val customRoot = temporaryFolder.newFolder("no-mirror-custom").toPath()
        val customResult = RuleSetManager(
            customRoot,
            client = customClient,
            defaultBaseUrl = "https://rules.example.invalid/geo/{category}/{short}.json",
        ).acquireRuleSet("geosite_example.json")
        assertEquals(RuleSetOutcome.FAILED, customResult.outcome)
        assertEquals(
            listOf(
                "https://rules.example.invalid/geo/geosite/example.srs",
                "https://rules.example.invalid/geo/geosite/example.json",
            ),
            customSeen,
        )
    }

    @Test
    fun oversizedRuleSetResponse_isRejectedWithBoundedRead() {
        val seen = ArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen.add(request.url.toString())
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Length", (RuleSetManager.MAX_RULESET_RESPONSE_BYTES + 1L).toString())
                .body("small".toResponseBody("application/octet-stream".toMediaType()))
                .build()
        }.build()
        val root = temporaryFolder.newFolder("oversized-ruleset").toPath()
        val result = RuleSetManager(
            root,
            client = client,
            defaultBaseUrl = "https://rules.example.invalid/{category}/{short}.json",
        ).acquireRuleSet("geosite_example.json")
        assertEquals(RuleSetOutcome.FAILED, result.outcome)
        assertTrue(result.error.orEmpty().contains("上限"))
        assertEquals(2, seen.size)
    }

    @Test
    fun urlBuilder_classificationAndValidation_matchWindowsContract() {
        assertEquals("geosite", RuleSetManager.getCategory("GEOSITE_example.json"))
        assertEquals("geoip", RuleSetManager.getCategory("geoip_cn.srs"))
        assertEquals("", RuleSetManager.getCategory("direct.json"))
        assertEquals("example", RuleSetManager.getShortName("geosite_example.json"))
        assertEquals("example", RuleSetManager.getShortName("geoip_example.SRS"))
        assertEquals("direct", RuleSetManager.getShortName("direct.json"))
        val template = "https://rules.example.invalid/{category}/{short}/{name}/{file}"
        assertEquals(
            "https://rules.example.invalid/geoip/cn/geoip_cn/geoip_cn.json",
            RuleSetManager.buildUrl(template, "geoip_cn.json"),
        )
        assertEquals(
            "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/example.json",
            RuleSetManager.buildUrl("", "geosite_example.json"),
        )
        assertTrue(RuleSetManager.validate("geosite_example.srs", sampleSrs(1)))
        assertFalse(
            RuleSetManager.validate(
                "geosite_example.srs",
                byteArrayOf('S'.code.toByte(), 'R'.code.toByte(), 'X'.code.toByte()) + ByteArray(20) { 1 },
            ),
        )
        assertTrue(RuleSetManager.validate("geosite_example.json", VALID_SOURCE_RULES.toByteArray()))
        assertFalse(RuleSetManager.validate("geosite_example.json", """{"rules":[]}""".toByteArray()))
        assertFalse(RuleSetManager.validate("geosite_example.json", """{"version":1,"rules":{}}""".toByteArray()))
        assertFalse(RuleSetManager.validate("geosite_example.json", "short".toByteArray()))
    }


    @Test
    fun defaultClient_httpTemplateWithLocalProxy_succeedsViaProxyAfterDirectFails() {
        val proxyServer = MockWebServer()
        val srs = sampleSrs(88)
        val seen = Collections.synchronizedList(ArrayList<String>())
        proxyServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen.add(request.url.toString())
                return if (request.target.contains("example.srs")) MockResponse(200, body = srs.decodeToString()) else MockResponse(404)
            }
        }
        proxyServer.start()
        try {
            val root = temporaryFolder.newFolder("proxy-fallback-http").toPath()
            writeFile(
                root,
                "running_config.json",
                """{"inbounds":[{"type":"mixed","listen":"127.0.0.1","listen_port":__PORT__}]}""".replace("__PORT__", proxyServer.port.toString()),
            )
            assertEquals(listOf(proxyServer.port), RuleSetManager.discoverLocalProxyPorts(root))
            val mgr = RuleSetManager(
                coreDirectory = root,
                client = null,
                defaultBaseUrl = "http://127.0.0.1:1/geo/{category}/{short}.json",
                localProxyPortsProvider = { listOf(proxyServer.port) },
            )
            val result = mgr.acquireRuleSet("geosite_example.json")
            assertEquals(RuleSetOutcome.DOWNLOADED, result.outcome)
            assertArrayEquals(srs, Files.readAllBytes(result.destination!!))
            assertTrue("proxy server must have received HTTP proxy request: $seen", seen.isNotEmpty())
        } finally {
            proxyServer.close()
        }
    }

    @Test
    fun updateAll_onlyMissingAndParallel_runsConcurrentlyAndExcludesCustomFiles() {
        val activeCount = java.util.concurrent.atomic.AtomicInteger(0)
        val maxConcurrent = java.util.concurrent.atomic.AtomicInteger(0)
        route { _ ->
            val cur = activeCount.incrementAndGet()
            maxConcurrent.updateAndGet { prev -> maxOf(prev, cur) }
            Thread.sleep(180L)
            activeCount.decrementAndGet()
            MockResponse(200, body = sampleSrs(5).decodeToString())
        }
        val root = temporaryFolder.newFolder("parallel-update").toPath()
        writeFile(
            root,
            "config.json",
            """{"route":{"rule_set":[{"type":"local","path":"../rulesets/geosite_a.json"},{"type":"local","path":"../rulesets/geosite_b.json"},{"type":"local","path":"../rulesets/geosite_c.json"},{"type":"local","path":"../rulesets/geosite_d.json"},{"type":"local","path":"../rulesets/custom_local.json"}]}}""",
        )
        val progress = Collections.synchronizedList(ArrayList<Int>())
        val results = manager(root).updateAll(
            coreRunning = false,
            force = false,
            onlyMissing = true,
            parallelism = 4,
            onProgress = { done, _ -> progress.add(done) },
        )
        assertEquals("custom_local.json must be excluded from updatable downloads", 4, results.size)
        assertTrue(results.all { it.succeeded })
        assertTrue("expected concurrent execution with parallelism=4, observed max=" + maxConcurrent.get(), maxConcurrent.get() >= 3)
        assertEquals(4, progress.last().toInt())

        val allForced = manager(root).updateAll(coreRunning = false, force = true, onlyMissing = false)
        assertEquals(4, allForced.size)
    }

    @Test
    fun cancelInFlight_isSafeAndIdempotentWhenNothingRunning() {
        val root = temporaryFolder.newFolder("cancel-idle").toPath()
        val mgr = manager(root)
        mgr.cancelInFlight()
        mgr.cancelInFlight()
    }

    private fun syntheticResponse(request: Request, code: Int, body: ByteArray): Response =
        Response.Builder()
            .request(request)
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Synthetic HTTP $code")
            .body(body.toResponseBody("application/octet-stream".toMediaType()))
            .build()
}

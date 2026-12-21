package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedModelsTest {
    @Test
    fun profileStore_roundTripsWithWindowsPascalCaseKeys_andOmitsUiOnlyFields() {
        val store = ProfileStore(
            listOf(
                ProfileItem(
                    id = "p1",
                    name = "示例订阅",
                    isRemote = true,
                    url = "https://profiles.example.invalid/demo",
                    fileName = "p1.json",
                    updateIntervalMinutes = 60,
                    lastUpdated = "2026-12-21T14:00:00+08:00",
                    nodeCount = 3,
                    uploadBytes = 10,
                    downloadBytes = 20,
                    totalBytes = 100,
                    expireTimestamp = 1_900_000_000,
                    parsedTrafficHint = "剩余 1.0 GB",
                    parsedExpireHint = "2030-01-01",
                ),
            ),
        )
        val encoded = SharedJson.encodeToString(ProfileStore.serializer(), store)
        val root = RelaxedJson.parseToJsonElement(encoded).jsonObject
        assertEquals(setOf("Profiles"), root.keys)
        val profiles = root.getValue("Profiles").jsonArray
        assertEquals(1, profiles.size)
        val item = profiles[0].jsonObject
        assertEquals(
            setOf(
                "Id", "Name", "IsRemote", "Url", "FileName", "UpdateIntervalMinutes", "LastUpdated", "NodeCount",
                "UploadBytes", "DownloadBytes", "TotalBytes", "ExpireTimestamp", "ParsedTrafficHint", "ParsedExpireHint",
            ),
            item.keys,
        )
        assertEquals("p1", item.getValue("Id").jsonPrimitive.content)
        assertEquals("示例订阅", item.getValue("Name").jsonPrimitive.content)
        assertTrue(item.getValue("IsRemote").jsonPrimitive.content.toBoolean())
        assertEquals(store, SharedJson.decodeFromString(ProfileStore.serializer(), encoded))
        assertFalse(encoded.contains("\"IsActive\""))
    }

    @Test
    fun appSettings_usesPascalCaseDefaults_andNeverWritesLegacyTunStack() {
        val encoded = SharedJson.encodeToString(AppSettings.serializer(), AppSettings())
        val root = RelaxedJson.parseToJsonElement(encoded).jsonObject
        assertTrue(root.containsKey("ClashMode"))
        assertTrue(root.containsKey("LastSelectedNodes"))
        assertTrue(root.containsKey("EnablePreMixin"))
        assertTrue(root.containsKey("EnablePostMixin"))
        assertTrue(root.containsKey("TunMtu"))
        assertFalse(root.containsKey("TunStack"))
        assertEquals("Rule", root.getValue("ClashMode").jsonPrimitive.content)
        val columns = root.getValue("ConnectionColumns").toString()
        assertTrue(columns.contains("\"ShowInbound\""))
        assertTrue(columns.contains("\"ShowIp\""))
        assertEquals(AppSettings(), SharedJson.decodeFromString(AppSettings.serializer(), encoded))
    }

    @Test
    fun syncManifestAndState_useWindowsCamelCaseContract() {
        val manifest = SyncManifest(revision = 3, updatedAt = "2026-12-21T06:00:00Z", sourceDevice = "android", sharedHash = "a".repeat(64))
        val manifestKeys = RelaxedJson.parseToJsonElement(SharedJson.encodeToString(SyncManifest.serializer(), manifest)).jsonObject.keys
        assertEquals(listOf("schemaVersion", "revision", "updatedAt", "sourceDevice", "sharedHash"), manifestKeys.toList())
        val state = SyncState(lastSyncedEtag = "\"etag-1\"", lastSyncedRevision = 3, lastSyncedSharedHash = "a".repeat(64), lastSyncedAt = "2026-12-21T06:00:00Z")
        val stateKeys = RelaxedJson.parseToJsonElement(SharedJson.encodeToString(SyncState.serializer(), state)).jsonObject.keys
        assertEquals(listOf("lastSyncedEtag", "lastSyncedRevision", "lastSyncedSharedHash", "lastSyncedAt"), stateKeys.toList())
        assertEquals(state, SharedJson.decodeFromString(SyncState.serializer(), SharedJson.encodeToString(SyncState.serializer(), state)))
    }
}

package com.volt.autoscan.catalog

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** JVM tests for hybrid catalogue caching, validation and optional provider refresh. */
class VehicleCatalogueRepositoryTest {
    private fun assetText(): String {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val file = File(dir, "app/src/main/assets/${VehicleCatalogueLoader.ASSET_NAME}")
            if (file.isFile) return file.readText()
            dir = dir.parentFile
        }
        error("Could not find bundled catalogue asset from user.dir=${System.getProperty("user.dir")}")
    }

    private class FakeStore : CatalogueCacheStore {
        val payloads = LinkedHashMap<String, String>()
        val timestamps = LinkedHashMap<String, Long>()
        var failWrites = false
        override suspend fun read(key: String): String? = payloads[key]
        override suspend fun updatedAtMs(key: String): Long? = timestamps[key]
        override suspend fun write(key: String, payload: String, updatedAtMs: Long) {
            if (failWrites) throw IllegalStateException("disk full")
            payloads[key] = payload
            timestamps[key] = updatedAtMs
        }
    }

    private fun bundled() = VehicleCatalogueLoader.parse(assetText())

    private fun providerPayload(provider: String = "test-provider"): String =
        assetText().replace("\"provider\":\"volt-bundled\"", "\"provider\":\"$provider\"")

    private fun minimalCatalogue(
        schema: Int = 2,
        brand: String = "TestBrand",
        model: String = "TestModel",
        year: Int = 2020,
        fuel: String = "Petrol",
        cc: Int = 1000,
        provenance: String = "THIRD_PARTY",
        popularity: Int = 0,
    ): String = """{
        "meta":{"schema":$schema,"provider":"test","version":"1","updatedAt":"2026-01-01","notes":"n","sources":["s"]},
        "brands":[{"b":"$brand","c":"IN","m":[{"n":"$model","y":[$year],
        "v":[{"f":"$fuel","cc":$cc,"p":"$provenance","s":"test source"}],"popularity":$popularity}]}]
    }""".trimIndent()

    @Test fun currentFallsBackToBundledAndPrefersValidatedCachedUpdate() = runBlocking {
        val store = FakeStore()
        val repo = VehicleCatalogueRepository(bundledLoader = ::bundled, cache = store, provider = null, clock = { 1234L })
        assertEquals("volt-bundled", repo.current().provider)
        assertFalse(repo.isCachedOverridePresent())

        val valid = providerPayload("cached-provider")
        store.payloads[VehicleCatalogueRepository.KEY_CATALOGUE] = valid
        store.timestamps[VehicleCatalogueRepository.KEY_CATALOGUE] = 555L
        val current = repo.current()
        assertEquals("cached-provider", current.provider)
        assertEquals(555L, repo.cachedUpdatedAtMs())
        assertTrue(repo.isCachedOverridePresent())

        // Corrupt or wrong-schema cached payloads are ignored safely in favour of the bundled asset.
        store.payloads[VehicleCatalogueRepository.KEY_CATALOGUE] = "not json"
        assertEquals("volt-bundled", repo.current().provider)
        store.payloads[VehicleCatalogueRepository.KEY_CATALOGUE] = minimalCatalogue(schema = 99)
        assertEquals("volt-bundled", repo.current().provider)
        store.payloads[VehicleCatalogueRepository.KEY_CATALOGUE] = minimalCatalogue(provenance = "MADE_UP")
        assertEquals("volt-bundled", repo.current().provider)
    }

    @Test fun refreshReturnsNoProviderForMissingProviderOrBlankUrl() = runBlocking {
        val noProvider = VehicleCatalogueRepository(bundledLoader = ::bundled, cache = FakeStore(), provider = null)
        assertEquals(CatalogueUpdateResult.NoProvider, noProvider.refresh("https://example.com/catalogue.json"))

        val provider = CatalogueUpdateProvider { providerPayload() }
        val repo = VehicleCatalogueRepository(bundledLoader = ::bundled, cache = FakeStore(), provider = provider)
        assertEquals(CatalogueUpdateResult.NoProvider, repo.refresh(null))
        assertEquals(CatalogueUpdateResult.NoProvider, repo.refresh("   "))
    }

    @Test fun refreshRejectsNonHttpsUrlsBeforeCallingProvider() = runBlocking {
        var called = false
        val provider = CatalogueUpdateProvider { called = true; providerPayload() }
        val repo = VehicleCatalogueRepository(bundledLoader = ::bundled, cache = FakeStore(), provider = provider)
        for (url in listOf("http://example.com/c.json", "file:///tmp/c.json", "ftp://example.com/c.json", "not a url", "https://")) {
            val result = repo.refresh(url)
            assertTrue("Expected failure for $url, got $result", result is CatalogueUpdateResult.Failed)
        }
        assertFalse(called)

        assertTrue(VehicleCatalogueRepository.isAllowedUpdateUrl("https://example.com/catalogue.json"))
        assertFalse(VehicleCatalogueRepository.isAllowedUpdateUrl("http://example.com/catalogue.json"))
        assertFalse(VehicleCatalogueRepository.isAllowedUpdateUrl("https://example.com/" + "a".repeat(501)))
        assertTrue(VehicleCatalogueRepository.isAllowedUpdateUrl("https://example.com/" + "a".repeat(470)))
        assertFalse(VehicleCatalogueRepository.isAllowedUpdateUrl(""))
    }

    @Test fun refreshValidatesAndCachesProviderUpdateOnlyOnSuccess() = runBlocking {
        val store = FakeStore()
        var response = providerPayload("provider-a")
        val provider = CatalogueUpdateProvider { response }
        var now = 10_000L
        val repo = VehicleCatalogueRepository(
            bundledLoader = ::bundled, cache = store, provider = provider, clock = { now },
        )

        val ok = repo.refresh("https://example.com/catalogue.json")
        assertTrue(ok is CatalogueUpdateResult.Updated)
        val updated = ok as CatalogueUpdateResult.Updated
        assertEquals("provider-a", updated.bundle.provider)
        assertEquals(now, updated.updatedAtMs)
        assertEquals(response, store.payloads[VehicleCatalogueRepository.KEY_CATALOGUE])
        assertEquals(now, store.timestamps[VehicleCatalogueRepository.KEY_CATALOGUE])
        assertEquals("provider-a", repo.current().provider)

        // Invalid payloads never overwrite the previously cached valid update.
        for (bad in listOf(
            "{}",
            "not json",
            minimalCatalogue(schema = 3),
            minimalCatalogue(schema = 0),
            minimalCatalogue(brand = " "),
            minimalCatalogue(model = " "),
            minimalCatalogue(year = 1800),
            minimalCatalogue(year = 2200),
            minimalCatalogue(fuel = " "),
            minimalCatalogue(cc = 10),
            minimalCatalogue(provenance = "MADE_UP"),
            minimalCatalogue(popularity = 101),
        )) {
            response = bad
            now += 100
            val result = repo.refresh("https://example.com/catalogue.json")
            assertTrue("Expected rejection for $bad", result is CatalogueUpdateResult.Failed)
            assertEquals("provider-a", repo.current().provider)
            assertEquals(10_000L, store.timestamps[VehicleCatalogueRepository.KEY_CATALOGUE])
        }

        // Provider/network errors are reported and leave cached data intact.
        val throwingRepo = VehicleCatalogueRepository(
            bundledLoader = ::bundled, cache = store,
            provider = CatalogueUpdateProvider { throw IllegalStateException("offline") },
            clock = { 20_000L },
        )
        val failedFetch = throwingRepo.refresh("https://example.com/catalogue.json")
        assertTrue(failedFetch is CatalogueUpdateResult.Failed)
        assertEquals("provider-a", throwingRepo.current().provider)
        assertEquals(10_000L, store.timestamps[VehicleCatalogueRepository.KEY_CATALOGUE])

        // Storage failure after validation reports failure and does not claim an update.
        store.failWrites = true
        response = providerPayload("provider-b")
        val failedWrite = repo.refresh("https://example.com/catalogue.json")
        assertTrue(failedWrite is CatalogueUpdateResult.Failed)
        store.failWrites = false
        assertEquals("provider-a", repo.current().provider)
    }

    @Test fun refreshRejectsOversizedPayloadsAndMissingCache() = runBlocking {
        val oversize = "x".repeat(HttpsCatalogueProvider.MAX_CATALOGUE_BYTES + 1)
        val repo = VehicleCatalogueRepository(
            bundledLoader = ::bundled,
            cache = FakeStore(),
            provider = CatalogueUpdateProvider { oversize },
        )
        val result = repo.refresh("https://example.com/catalogue.json")
        assertTrue(result is CatalogueUpdateResult.Failed)
        assertTrue((result as CatalogueUpdateResult.Failed).message.contains("larger"))

        val noCache = VehicleCatalogueRepository(
            bundledLoader = ::bundled,
            cache = null,
            provider = CatalogueUpdateProvider { minimalCatalogue() },
        )
        val noCacheResult = noCache.refresh("https://example.com/catalogue.json")
        assertTrue(noCacheResult is CatalogueUpdateResult.Failed)
        assertTrue((noCacheResult as CatalogueUpdateResult.Failed).message.contains("cache"))
        assertEquals("volt-bundled", noCache.current().provider)
    }

    @Test fun recentIdsAreOrderedDeduplicatedAndBounded() = runBlocking {
        val store = FakeStore()
        var now = 1_000L
        val repo = VehicleCatalogueRepository(
            bundledLoader = ::bundled, cache = store, provider = null, clock = { now },
        )
        assertEquals(emptyList<String>(), repo.recentIds())

        repo.recordRecent("")
        assertEquals(emptyList<String>(), repo.recentIds())

        for (i in 1..15) {
            now += 1
            repo.recordRecent("id-$i")
        }
        // Most recent first, capped at MAX_RECENT.
        assertEquals(
            (15 downTo 4).map { "id-$it" },
            repo.recentIds(),
        )
        assertTrue(repo.recentIds().size == VehicleCatalogueRepository.MAX_RECENT)

        // Re-recording moves the id to the front without duplicating it.
        repo.recordRecent("id-10")
        val updated = repo.recentIds()
        assertEquals("id-10", updated.first())
        assertEquals(1, updated.count { it == "id-10" })
        assertEquals(VehicleCatalogueRepository.MAX_RECENT, updated.size)

        // Recent ids resolve against the current bundle and unknown/stale ids are dropped.
        val bundle = repo.current()
        val firstEntry = bundle.entries.first()
        val lastEntry = bundle.entries.last()
        repo.recordRecent(firstEntry.id)
        repo.recordRecent(lastEntry.id)
        val resolved = bundle.recentEntries(repo.recentIds() + listOf("missing", firstEntry.id))
        assertEquals(listOf(lastEntry.id, firstEntry.id), resolved.map { it.id })

        // Malformed persisted state degrades to empty rather than throwing.
        store.payloads[VehicleCatalogueRepository.KEY_RECENT] = "not-json"
        assertEquals(emptyList<String>(), repo.recentIds())
    }

    @Test fun repositoryWithoutCacheIsReadOnlyAndStillReturnsBundledCatalogue() = runBlocking {
        val repo = VehicleCatalogueRepository(
            bundledLoader = ::bundled, cache = null, provider = null, clock = { 42L },
        )
        assertEquals("volt-bundled", repo.current().provider)
        assertNull(repo.cachedUpdatedAtMs())
        repo.recordRecent("hyundai-i20-pb-2011-petrol-1197")
        assertEquals(emptyList<String>(), repo.recentIds())
        assertFalse(repo.isCachedOverridePresent())
        assertEquals(repo.bundled().entries.size, repo.current().entries.size)
    }
}

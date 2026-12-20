package com.volt.autoscan.catalog

import com.volt.autoscan.data.CatalogueCacheDao
import com.volt.autoscan.data.CatalogueCacheEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Provider-independent catalogue update interface (tests use a fake; the app uses HTTPS). */
fun interface CatalogueUpdateProvider {
    suspend fun fetch(url: String): String
}

/** Small persistence contract so the hybrid catalogue can be tested on the JVM without Android. */
interface CatalogueCacheStore {
    suspend fun read(key: String): String?
    suspend fun updatedAtMs(key: String): Long?
    suspend fun write(key: String, payload: String, updatedAtMs: Long)
}

/** Room-backed cache implementation used on device (Room schema v5 `catalogue_cache`). */
class RoomCatalogueCacheStore(private val dao: CatalogueCacheDao) : CatalogueCacheStore {
    override suspend fun read(key: String): String? = dao.get(key)
    override suspend fun updatedAtMs(key: String): Long? = dao.updatedAt(key)
    override suspend fun write(key: String, payload: String, updatedAtMs: Long) {
        dao.upsert(CatalogueCacheEntity(cacheKey = key, payload = payload, updatedAtMs = updatedAtMs))
    }
}

/** Minimal HTTPS GET provider for an explicitly configured, user-triggered catalogue update. */
class HttpsCatalogueProvider : CatalogueUpdateProvider {
    override suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        val parsed = URL(url)
        if (parsed.protocol != "https" || parsed.host.isNullOrBlank()) {
            throw IOException("Catalogue update URL must be HTTPS")
        }
        val conn = parsed.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "volt-autoscan/catalogue")
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("Catalogue provider returned HTTP $code")
            val declared = conn.contentLengthLong
            if (declared > MAX_CATALOGUE_BYTES) throw IOException("Catalogue update is larger than ${MAX_CATALOGUE_BYTES / 1024} KB")
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (out.size() + read > MAX_CATALOGUE_BYTES) {
                        throw IOException("Catalogue update exceeds ${MAX_CATALOGUE_BYTES / 1024} KB")
                    }
                    out.write(buffer, 0, read)
                }
            }
            out.toString("UTF-8")
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val MAX_CATALOGUE_BYTES = 2 * 1024 * 1024
    }
}

sealed class CatalogueUpdateResult {
    data class Updated(val bundle: CatalogueBundle, val updatedAtMs: Long) : CatalogueUpdateResult()
    data object NoProvider : CatalogueUpdateResult()
    data class Failed(val message: String) : CatalogueUpdateResult()
}

/**
 * Hybrid catalogue repository:
 *  - bundled asset is always the offline, no-network fallback;
 *  - a previously validated update cached in Room is preferred when present;
 *  - provider refresh is explicit and opt-in, validates schema/content/provenance, rejects
 *    oversized/malformed/wrong-schema payloads and never replaces the bundled fallback;
 *  - recent stable entry IDs are cached in Room, never uploaded anywhere.
 */
class VehicleCatalogueRepository(
    private val bundledLoader: () -> CatalogueBundle,
    private val cache: CatalogueCacheStore? = null,
    private val provider: CatalogueUpdateProvider? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    /** Current catalogue: validated cached update if usable, otherwise the bundled offline asset. */
    suspend fun current(): CatalogueBundle {
        val cached = runCatching { cache?.read(KEY_CATALOGUE) }.getOrNull()
        if (!cached.isNullOrBlank()) {
            val parsed = runCatching {
                VehicleCatalogueLoader.parse(cached).validatedForUpdate()
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return withContext(Dispatchers.IO) { bundledLoader() }
    }

    /** Bundled asset only (never the cached provider update); useful for provenance/reset checks. */
    suspend fun bundled(): CatalogueBundle = withContext(Dispatchers.IO) { bundledLoader() }

    suspend fun cachedUpdatedAtMs(): Long? = runCatching { cache?.updatedAtMs(KEY_CATALOGUE) }.getOrNull()

    /** True when a previously validated provider update is cached and currently used. */
    suspend fun isCachedOverridePresent(): Boolean {
        val cached = runCatching { cache?.read(KEY_CATALOGUE) }.getOrNull()
        if (cached.isNullOrBlank()) return false
        return runCatching { VehicleCatalogueLoader.parse(cached).validatedForUpdate() }.isSuccess
    }

    /**
     * Fetches and validates an optional provider update. Returns [CatalogueUpdateResult.Failed]
     * on any network, HTTP, JSON, schema or cache error, leaving the current catalogue intact.
     */
    suspend fun refresh(updateUrl: String?): CatalogueUpdateResult {
        val url = updateUrl?.trim().orEmpty()
        val fetchProvider = provider ?: return CatalogueUpdateResult.NoProvider
        if (url.isEmpty()) return CatalogueUpdateResult.NoProvider
        if (!isAllowedUpdateUrl(url)) {
            return CatalogueUpdateResult.Failed("Catalogue update URL must be an https:// URL (no local/cleartext endpoints).")
        }
        val raw = runCatching { withContext(Dispatchers.IO) { fetchProvider.fetch(url) } }
            .getOrElse { return CatalogueUpdateResult.Failed("Catalogue update failed: ${it.message ?: "network error"}") }
        if (raw.length > HttpsCatalogueProvider.MAX_CATALOGUE_BYTES) {
            return CatalogueUpdateResult.Failed("Rejected catalogue update: file is larger than ${HttpsCatalogueProvider.MAX_CATALOGUE_BYTES / 1024} KB.")
        }
        val bundle = runCatching { VehicleCatalogueLoader.parse(raw).validatedForUpdate() }
            .getOrElse { return CatalogueUpdateResult.Failed("Rejected catalogue update: ${it.message ?: "invalid catalogue data"}") }
        val now = clock()
        val store = cache
            ?: return CatalogueUpdateResult.Failed("No Room catalogue cache is available; keeping the bundled offline catalogue.")
        val cached = runCatching { store.write(KEY_CATALOGUE, raw, now) }
        if (cached.isFailure) {
            return CatalogueUpdateResult.Failed("Validated update could not be cached: ${cached.exceptionOrNull()?.message ?: "storage error"}")
        }
        return CatalogueUpdateResult.Updated(bundle, now)
    }

    suspend fun recordRecent(entryId: String) {
        if (entryId.isBlank()) return
        val store = cache ?: return
        runCatching {
            val existing = recentIds()
            val updated = (listOf(entryId) + existing.filter { it != entryId }).take(MAX_RECENT)
            val array = JSONArray()
            for (id in updated) array.put(id)
            store.write(KEY_RECENT, array.toString(), clock())
        }
    }

    suspend fun recentIds(): List<String> {
        val raw = runCatching { cache?.read(KEY_RECENT) }.getOrNull() ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until minOf(array.length(), MAX_RECENT))
                .mapNotNull { array.optString(it).takeIf { id -> id.isNotBlank() } }
                .distinct()
        }.getOrDefault(emptyList())
    }

    companion object {
        const val KEY_CATALOGUE = "catalogue_json"
        const val KEY_RECENT = "recent_entries"
        const val MAX_RECENT = 12

        /** Provider updates are HTTPS-only; misconfigured/local endpoints are rejected before fetch. */
        fun isAllowedUpdateUrl(url: String): Boolean = try {
            val parsed = URL(url)
            parsed.protocol == "https" && !parsed.host.isNullOrBlank() && url.length <= 500
        } catch (_: Exception) {
            false
        }
    }
}

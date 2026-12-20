package com.volt.autoscan.catalog

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale

/**
 * Hybrid vehicle catalogue model. The bundled asset is a compact, offline India-first snapshot;
 * optional validated provider updates are cached in Room by [VehicleCatalogueRepository]. All
 * specifications keep their provenance label and remain user-overridable. No VIN lookup,
 * scraping, account or mandatory network access is involved.
 */
data class CatalogueVariant(
    val fuel: String,
    val cc: Int,
    val provenance: String,
    val source: String,
)

data class CatalogueModel(
    val name: String,
    val years: List<Int>,
    val variants: List<CatalogueVariant>,
    /** Common search aliases, e.g. "Elite i20", "i20 PB", "Swift Dzire". */
    val aliases: List<String> = emptyList(),
    /** Editorial India-market popularity weight (0 = unranked). Not a specification. */
    val popularity: Int = 0,
    /** Generic visual body-style hint: hatchback/sedan/suv/mpv/pickup/van/coupe/ev or blank. */
    val bodyStyle: String = "",
)

data class CatalogueBrand(
    val name: String,
    val country: String,
    val models: List<CatalogueModel>,
    val aliases: List<String> = emptyList(),
)

data class CatalogueEntry(
    val id: String,
    val brand: CatalogueBrand,
    val model: CatalogueModel,
    val year: Int,
    val variant: CatalogueVariant,
) {
    val displayName: String get() = "$year ${brand.name} ${model.name} ${variant.fuel} ${variant.cc} cc"
    val searchBlob: String by lazy {
        buildString {
            append(brand.name); append(' '); append(brand.aliases.joinToString(" ")); append(' ')
            append(model.name); append(' '); append(model.aliases.joinToString(" ")); append(' ')
            append(year); append(' '); append(variant.fuel); append(' '); append(variant.cc); append(' ')
            append(id); append(' '); append(model.bodyStyle)
        }
    }
}

/** Stable, readable IDs: `i20 (PB)` becomes `i20-pb`, never `i20--pb-`. */
private fun slug(value: String): String = value.lowercase(Locale.ROOT)
    .replace(Regex("[^a-z0-9]+"), "-")
    .replace(Regex("-{2,}"), "-")
    .trim('-')

/** Normalises user search text across punctuation, aliases and spacing. */
internal fun normalizeCatalogueQuery(value: String): String =
    value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

data class CatalogueBundle(
    val notes: String,
    val sources: List<String>,
    val brands: List<CatalogueBrand>,
    val schema: Int = 1,
    val provider: String = "volt-bundled",
    val version: String = "",
    val updatedAt: String = "",
) {
    val entries: List<CatalogueEntry> by lazy {
        buildList {
            for (brand in brands) for (model in brand.models) for (year in model.years) {
                for (variant in model.variants) {
                    add(
                        CatalogueEntry(
                            id = listOf(brand.name, model.name, year.toString(), variant.fuel, variant.cc.toString())
                                .joinToString("-") { slug(it) },
                            brand = brand, model = model, year = year, variant = variant,
                        )
                    )
                }
            }
        }
    }

    private val entriesById: Map<String, CatalogueEntry> by lazy { entries.associateBy { it.id } }

    private fun textMatches(haystack: String, tokens: List<String>): Boolean =
        tokens.all { haystack.contains(it) }

    fun brandsMatching(query: String): List<CatalogueBrand> {
        val q = normalizeCatalogueQuery(query)
        if (q.isEmpty()) return brands
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        return brands.filter { brand ->
            textMatches(normalizeCatalogueQuery(brand.name + " " + brand.aliases.joinToString(" ")), tokens)
        }
    }

    fun modelsMatching(brandName: String, query: String): List<CatalogueModel> {
        val brand = brandsMatching(brandName).firstOrNull { it.name.equals(brandName.trim(), ignoreCase = true) }
            ?: brandsMatching(brandName).firstOrNull() ?: return emptyList()
        val q = normalizeCatalogueQuery(query)
        if (q.isEmpty()) return brand.models
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        return brand.models.filter { model ->
            textMatches(normalizeCatalogueQuery(model.name + " " + model.aliases.joinToString(" ")), tokens)
        }
    }

    fun variantsFor(brandName: String, modelName: String, year: Int): List<CatalogueVariant> {
        val brand = brandsMatching(brandName).firstOrNull() ?: return emptyList()
        val model = brand.models.firstOrNull { it.name.equals(modelName.trim(), ignoreCase = true) }
            ?: return emptyList()
        return model.variants.filter { year in model.years }
    }

    /** Catalogue body-style hint for a brand/model pair, or null when unavailable. */
    fun bodyStyleFor(brandName: String, modelName: String): String? {
        val brand = brands.firstOrNull { it.name.equals(brandName.trim(), ignoreCase = true) } ?: return null
        val model = brand.models.firstOrNull { it.name.equals(modelName.trim(), ignoreCase = true) } ?: return null
        return model.bodyStyle.takeIf { it.isNotBlank() }
    }

    fun match(requestedBrand: String, requestedModel: String, year: Int, fuel: String, cc: Double): CatalogueEntry? =
        entries.firstOrNull { entry ->
            entry.brand.name.equals(requestedBrand, ignoreCase = true) &&
                entry.model.name.equals(requestedModel, ignoreCase = true) &&
                entry.year == year && entry.variant.fuel.equals(fuel, ignoreCase = true) &&
                kotlin.math.abs(entry.variant.cc - cc) <= 1.0
        }

    /**
     * Searches brand, model, aliases, fuel, year, displacement and stable IDs. Results are
     * collapsed to the newest matching year per brand/model/fuel/displacement so a broad query
     * stays compact, then ranked by model popularity and name relevance.
     */
    fun search(query: String, limit: Int = 40): List<CatalogueEntry> {
        val q = normalizeCatalogueQuery(query)
        if (q.isEmpty() || limit <= 0) return emptyList()
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        val collapsed = LinkedHashMap<String, CatalogueEntry>()
        for (entry in entries) {
            if (!textMatches(normalizeCatalogueQuery(entry.searchBlob), tokens)) continue
            val key = "${entry.brand.name}|${entry.model.name}|${entry.variant.fuel}|${entry.variant.cc}"
            val existing = collapsed[key]
            if (existing == null || entry.year > existing.year) collapsed[key] = entry
        }
        fun rank(entry: CatalogueEntry): Int {
            val modelName = normalizeCatalogueQuery(entry.model.name)
            val brandName = normalizeCatalogueQuery(entry.brand.name)
            var score = entry.model.popularity
            if (modelName == q) score += 1000
            if (modelName.startsWith(q)) score += 600
            if (normalizeCatalogueQuery(entry.model.aliases.joinToString(" ")).split(' ').any { it == q }) score += 700
            if (normalizeCatalogueQuery(entry.model.name + " " + entry.model.aliases.joinToString(" ")).split(' ')
                    .any { it.startsWith(tokens.first()) }
            ) score += 120
            if (brandName.startsWith(tokens.first())) score += 40
            return score
        }
        return collapsed.values
            .sortedWith(
                compareByDescending<CatalogueEntry> { rank(it) }
                    .thenByDescending { it.model.popularity }
                    .thenByDescending { it.year }
                    .thenBy { it.brand.name }
                    .thenBy { it.model.name }
                    .thenBy { it.variant.cc },
            )
            .take(limit)
    }

    /** Latest-year representative entry per editorially ranked popular model. Never spec-inventing. */
    fun popularEntries(limit: Int = 10): List<CatalogueEntry> {
        if (limit <= 0) return emptyList()
        return brands.flatMap { brand ->
            brand.models.filter { it.popularity > 0 }.mapNotNull { model ->
                val year = model.years.maxOrNull() ?: return@mapNotNull null
                val variant = model.variants.firstOrNull { it.fuel.equals("Petrol", ignoreCase = true) }
                    ?: model.variants.firstOrNull() ?: return@mapNotNull null
                CatalogueEntry(
                    id = listOf(brand.name, model.name, year.toString(), variant.fuel, variant.cc.toString())
                        .joinToString("-") { slug(it) },
                    brand = brand, model = model, year = year, variant = variant,
                )
            }
        }.sortedWith(
            compareByDescending<CatalogueEntry> { it.model.popularity }
                .thenBy { it.brand.name }
                .thenBy { it.model.name },
        ).take(limit)
    }

    /** Resolves persisted recent stable IDs in recency order, dropping ids no longer present. */
    fun recentEntries(ids: List<String>, limit: Int = 12): List<CatalogueEntry> =
        ids.asSequence().mapNotNull { entriesById[it] }.distinctBy { it.id }.take(limit.coerceAtLeast(0)).toList()

    /**
     * Validates a provider-supplied bundle before it may be cached. Rejects wrong schema versions,
     * empty catalogues, blank names/IDs, out-of-range years/displacements and unknown provenance.
     */
    fun validatedForUpdate(): CatalogueBundle {
        require(schema in 1..MAX_SCHEMA) { "Unsupported catalogue schema $schema" }
        require(brands.isNotEmpty()) { "Catalogue contains no brands" }
        val models = brands.flatMap { it.models }
        require(models.isNotEmpty()) { "Catalogue contains no models" }
        val allowed = setOf("VERIFIED", "THIRD_PARTY", "ESTIMATED", "USER_ENTERED")
        for (brand in brands) {
            require(brand.name.isNotBlank()) { "Brand name is blank" }
            for (model in brand.models) {
                require(model.name.isNotBlank()) { "Model name is blank" }
                require(model.years.isNotEmpty()) { "Model ${model.name} has no years" }
                require(model.years.all { it in 1900..2100 }) { "Model ${model.name} has out-of-range years" }
                require(model.variants.isNotEmpty()) { "Model ${model.name} has no variants" }
                require(model.popularity in 0..100) { "Model ${model.name} popularity out of range" }
                for (variant in model.variants) {
                    require(variant.fuel.isNotBlank()) { "Model ${model.name} has a blank fuel" }
                    require(variant.provenance in allowed) { "Unknown provenance ${variant.provenance}" }
                    require(variant.cc == 0 || variant.cc in 50..10_000) { "Invalid displacement ${variant.cc}" }
                }
            }
        }
        val entries = entries
        require(entries.isNotEmpty()) { "Catalogue has no entries" }
        require(entries.all { it.id.isNotBlank() }) { "Catalogue entry has a blank id" }
        require(entries.map { it.id }.distinct().size == entries.size) { "Catalogue contains duplicate entry IDs" }
        return this
    }

    companion object {
        const val MAX_SCHEMA = 2
    }
}

object VehicleCatalogueLoader {
    const val ASSET_NAME = "vehicle_catalog_v1.json"

    fun load(context: Context): CatalogueBundle {
        val json = context.assets.open(ASSET_NAME).use { stream ->
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        }
        return parse(json)
    }

    fun parse(json: String): CatalogueBundle {
        val root = JSONObject(json)
        val meta = root.optJSONObject("meta")
        val array = root.getJSONArray("brands")
        val brands = buildList {
            for (i in 0 until array.length()) {
                val b = array.getJSONObject(i)
                val models = buildList {
                    val ma = b.getJSONArray("m")
                    for (j in 0 until ma.length()) {
                        val m = ma.getJSONObject(j)
                        val ya = m.getJSONArray("y")
                        val years = (0 until ya.length()).map { ya.getInt(it) }
                        val va = m.getJSONArray("v")
                        val variants = (0 until va.length()).map { k ->
                            val v = va.getJSONObject(k)
                            CatalogueVariant(
                                fuel = v.getString("f"), cc = v.getInt("cc"),
                                provenance = v.optString("p", "THIRD_PARTY"),
                                source = v.optString("s", "VOLT bundled catalogue"),
                            )
                        }
                        add(
                            CatalogueModel(
                                name = m.getString("n"),
                                years = years,
                                variants = variants,
                                aliases = m.optJSONArray("aliases")?.let { aliases ->
                                    (0 until aliases.length()).map { aliases.getString(it) }
                                } ?: emptyList(),
                                popularity = m.optInt("popularity", 0),
                                bodyStyle = m.optString("bodyStyle", ""),
                            )
                        )
                    }
                }
                add(
                    CatalogueBrand(
                        name = b.getString("b"),
                        country = b.optString("c", ""),
                        models = models,
                        aliases = b.optJSONArray("aliases")?.let { aliases ->
                            (0 until aliases.length()).map { aliases.getString(it) }
                        } ?: emptyList(),
                    )
                )
            }
        }
        return CatalogueBundle(
            notes = meta?.optString("notes", "") ?: "",
            sources = meta?.optJSONArray("sources")?.let { arr ->
                (0 until arr.length()).map { arr.getString(it) }
            } ?: emptyList(),
            brands = brands,
            schema = meta?.optInt("schema", 1) ?: 1,
            provider = meta?.optString("provider", "volt-bundled") ?: "volt-bundled",
            version = meta?.optString("version", "") ?: "",
            updatedAt = meta?.optString("updatedAt", "") ?: "",
        )
    }
}

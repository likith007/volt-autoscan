package com.volt.autoscan.catalog

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Compact offline vehicle catalogue. Bundled as an app asset; no network access, scraping or
 * 180 MB VIN dump. All specs are labelled with provenance and may be overridden by the user.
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
)

data class CatalogueBrand(
    val name: String,
    val country: String,
    val models: List<CatalogueModel>,
)

data class CatalogueEntry(
    val id: String,
    val brand: CatalogueBrand,
    val model: CatalogueModel,
    val year: Int,
    val variant: CatalogueVariant,
) {
    val displayName: String get() = "$year ${brand.name} ${model.name} ${variant.fuel} ${variant.cc} cc"
}

/** Stable, readable IDs: `i20 (PB)` becomes `i20-pb`, never `i20--pb-`. */
private fun slug(value: String): String = value.lowercase()
    .replace(Regex("[^a-z0-9]+"), "-")
    .replace(Regex("-{2,}"), "-")
    .trim('-')

data class CatalogueBundle(
    val notes: String,
    val sources: List<String>,
    val brands: List<CatalogueBrand>,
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

    fun brandsMatching(query: String): List<CatalogueBrand> {
        val q = query.trim().lowercase()
        return if (q.isEmpty()) brands else brands.filter { it.name.lowercase().contains(q) }
    }

    fun modelsMatching(brandName: String, query: String): List<CatalogueModel> {
        val brand = brandsMatching(brandName).firstOrNull() ?: return emptyList()
        val q = query.trim().lowercase()
        return if (q.isEmpty()) brand.models else brand.models.filter { it.name.lowercase().contains(q) }
    }

    fun variantsFor(brandName: String, modelName: String, year: Int): List<CatalogueVariant> {
        val brand = brandsMatching(brandName).firstOrNull() ?: return emptyList()
        val model = brand.models.firstOrNull { it.name.equals(modelName.trim(), ignoreCase = true) }
            ?: return emptyList()
        return model.variants.filter { year in model.years }
    }

    fun match(requestedBrand: String, requestedModel: String, year: Int, fuel: String, cc: Double): CatalogueEntry? =
        entries.firstOrNull { entry ->
            entry.brand.name.equals(requestedBrand, ignoreCase = true) &&
                entry.model.name.equals(requestedModel, ignoreCase = true) &&
                entry.year == year && entry.variant.fuel.equals(fuel, ignoreCase = true) &&
                kotlin.math.abs(entry.variant.cc - cc) <= 1.0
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
                        add(CatalogueModel(m.getString("n"), years, variants))
                    }
                }
                add(CatalogueBrand(b.getString("b"), b.optString("c", ""), models))
            }
        }
        return CatalogueBundle(
            notes = meta?.optString("notes", "") ?: "",
            sources = meta?.optJSONArray("sources")?.let { arr ->
                (0 until arr.length()).map { arr.getString(it) }
            } ?: emptyList(),
            brands = brands,
        )
    }
}

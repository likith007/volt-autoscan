package com.volt.autoscan.catalog

import com.volt.autoscan.VehicleFuelKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Verifies the bundled offline catalogue without network access or an emulator. */
class VehicleCatalogueTest {
    private fun loadAsset(): CatalogueBundle {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val file = File(dir, "app/src/main/assets/${VehicleCatalogueLoader.ASSET_NAME}")
            if (file.isFile) return VehicleCatalogueLoader.parse(file.readText())
            dir = dir.parentFile
        }
        error("Could not find bundled catalogue asset from user.dir=${System.getProperty("user.dir")}")
    }

    @Test fun bundledCatalogueIsCompactIndiaFirstAndProvenanceLabelled() {
        val bundle = loadAsset()
        assertEquals(26, bundle.brands.size)
        assertEquals(187, bundle.brands.sumOf { it.models.size })
        assertEquals(471, bundle.brands.sumOf { b -> b.models.sumOf { it.variants.size } })
        assertEquals(6519, bundle.entries.size)
        assertTrue(bundle.notes.contains("Not exhaustive", ignoreCase = true))
        assertTrue(bundle.sources.isNotEmpty())
        assertEquals(listOf("Hyundai", "Maruti Suzuki", "Tata", "Mahindra", "Kia"), bundle.brands.take(5).map { it.name })

        for (entry in bundle.entries) {
            assertTrue(entry.id.isNotBlank())
            // Electric entries intentionally carry cc = 0: no engine displacement exists.
            assertTrue(entry.variant.cc == 0 || entry.variant.cc in 50..10_000)
            assertEquals("THIRD_PARTY", entry.variant.provenance)
            assertTrue(entry.variant.source.isNotBlank())
            assertTrue(entry.year in 1900..2100)
        }
    }

    @Test fun cascadeHelpersAndManualFallbackStayHonest() {
        val bundle = loadAsset()
        assertEquals(2, bundle.modelsMatching("hyundai", "i20").size)
        assertTrue(bundle.modelsMatching("Hyundai", "i20 (PB)").any { it.name == "i20 (PB)" })
        assertTrue(bundle.variantsFor("Hyundai", "i20 (PB)", 2011).any { it.fuel == "Petrol" && it.cc == 1197 })
        assertTrue(bundle.variantsFor("Hyundai", "i20 (PB)", 1899).isEmpty())

        val entry = bundle.match("Hyundai", "i20 (PB)", 2011, "Petrol", 1197.0)
        assertNotNull(entry)
        assertEquals("hyundai-i20-pb-2011-petrol-1197", entry!!.id)
        assertEquals("2011 Hyundai i20 (PB) Petrol 1197 cc", entry.displayName)
        // No invented fallback: an unknown trim/fuel is not matched.
        assertEquals(null, bundle.match("Hyundai", "i20 (PB)", 2011, "Hydrogen", 1197.0))
        assertEquals(null, bundle.match("Unknown", "Model", 2011, "Petrol", 1197.0))
    }

    @Test fun fuelKindMappingIsExplicitAndUnknownValuesStayUnspecified() {
        assertEquals(VehicleFuelKind.PETROL, VehicleFuelKind.fromCatalogue("Petrol"))
        assertEquals(VehicleFuelKind.DIESEL, VehicleFuelKind.fromCatalogue("diesel"))
        assertEquals(VehicleFuelKind.CNG, VehicleFuelKind.fromCatalogue("CNG"))
        assertEquals(VehicleFuelKind.LPG, VehicleFuelKind.fromCatalogue("LPG"))
        assertEquals(VehicleFuelKind.HYBRID, VehicleFuelKind.fromCatalogue("Hybrid"))
        assertEquals(VehicleFuelKind.ELECTRIC, VehicleFuelKind.fromCatalogue("EV"))
        assertEquals(VehicleFuelKind.OTHER, VehicleFuelKind.fromCatalogue("hydrogen"))
        assertEquals(VehicleFuelKind.OTHER, VehicleFuelKind.from(null))
        assertEquals(VehicleFuelKind.OTHER, VehicleFuelKind.from("E10"))
    }

    @Test fun schema2MetadataAliasesPopularityAndBodyStyleAreLoaded() {
        val bundle = loadAsset()
        assertEquals(2, bundle.schema)
        assertEquals("volt-bundled", bundle.provider)
        assertEquals("2026.12", bundle.version)
        assertEquals("2026-12-20", bundle.updatedAt)
        val hyundai = bundle.brands.first { it.name == "Hyundai" }
        val i20Pb = hyundai.models.first { it.name == "i20 (PB)" }
        assertTrue(i20Pb.aliases.contains("i20 PB"))
        assertTrue(i20Pb.popularity > 0)
        assertEquals("hatchback", i20Pb.bodyStyle)
        assertEquals("hatchback", bundle.bodyStyleFor("hyundai", "i20 (pb)"))
        assertEquals("suv", bundle.bodyStyleFor("Hyundai", "Creta"))
        assertEquals(null, bundle.bodyStyleFor("Unknown", "Model"))
    }

    @Test fun searchCoversAliasesBrandsModelsFuelsAndCollapsesToNewestYear() {
        val bundle = loadAsset()
        assertEquals(emptyList<CatalogueEntry>(), bundle.search(""))
        assertEquals(emptyList<CatalogueEntry>(), bundle.search("   "))
        assertEquals(emptyList<CatalogueEntry>(), bundle.search("definitely-not-a-real-model"))

        val i20PbResults = bundle.search("i20 PB")
        assertTrue(i20PbResults.isNotEmpty())
        assertEquals("i20 (PB)", i20PbResults.first().model.name)
        assertEquals("Hyundai", i20PbResults.first().brand.name)
        assertTrue(i20PbResults.first().year >= 2008)

        // Search by alias works even when the alias is not the model name.
        assertTrue(bundle.search("Elite i20").any { it.model.name == "i20 (PB)" || it.model.name == "i20" })
        assertTrue(bundle.search("Swift Dzire").any { it.brand.name == "Maruti Suzuki" && it.model.name == "Dzire" })
        assertTrue(bundle.search("Hyundai India").any { it.brand.name == "Hyundai" })
        assertTrue(bundle.search("1197").any { it.variant.cc == 1197 })
        assertTrue(bundle.search("Diesel").any { it.variant.fuel == "Diesel" })

        // Search results are collapsed to one (newest) year per brand/model/fuel/displacement.
        val creta = bundle.search("Creta", limit = 100)
        assertEquals(creta.size, creta.distinctBy { "${it.brand.name}/${it.model.name}/${it.variant.fuel}/${it.variant.cc}" }.size)
        assertTrue(creta.isNotEmpty())
        assertEquals(bundle.brands.first { it.name == "Hyundai" }.models.first { it.name == "Creta" }.years.max(), creta.first().year)
        // Limit is respected.
        assertEquals(5, bundle.search("a", limit = 5).size)
        assertEquals(emptyList<CatalogueEntry>(), bundle.search("a", limit = 0))
    }

    @Test fun popularAndRecentEntriesStayBoundedAndResolveStableIds() {
        val bundle = loadAsset()
        val popular = bundle.popularEntries(10)
        assertEquals(10, popular.size)
        assertTrue(popular.all { it.model.popularity > 0 })
        val popularities = popular.map { it.model.popularity }
        assertEquals(popularities.sortedDescending(), popularities)
        assertEquals(emptyList<CatalogueEntry>(), bundle.popularEntries(0))

        val id = "hyundai-i20-pb-2011-petrol-1197"
        val resolved = bundle.recentEntries(listOf("missing", id, id, "hyundai-i20-pb-2011-petrol-1197"))
        assertEquals(1, resolved.size)
        assertEquals(id, resolved.first().id)
        assertEquals("2011 Hyundai i20 (PB) Petrol 1197 cc", resolved.first().displayName)
        assertEquals(0, bundle.recentEntries(listOf(id), limit = 0).size)
    }

    @Test fun updateValidationRejectsMalformedOrDangerousCatalogues() {
        // The bundled catalogue itself is valid.
        assertNotNull(loadAsset().validatedForUpdate())

        fun minimal(
            schema: Int = 2,
            brands: String = """[{"b":"Test","c":"IN","m":[{"n":"Model","y":[2020],"v":[{"f":"Petrol","cc":1000,"p":"THIRD_PARTY","s":"test"}]}]}]""",
        ) = VehicleCatalogueLoader.parse(
            """{"meta":{"schema":$schema,"provider":"test","version":"1","updatedAt":"2026-01-01","notes":"","sources":[]},"brands":$brands}"""
        )

        fun rejected(bundle: CatalogueBundle) {
            val failed = runCatching { bundle.validatedForUpdate() }.isFailure
            assertTrue("Expected validation failure for $bundle", failed)
        }

        assertNotNull(minimal().validatedForUpdate())
        rejected(minimal(schema = 0))
        rejected(minimal(schema = 3))
        rejected(minimal(brands = "[]"))
        rejected(minimal(brands = """[{"b":" ","m":[{"n":"M","y":[2020],"v":[{"f":"Petrol","cc":1000,"p":"THIRD_PARTY","s":"s"}]}]}]"""))
        rejected(minimal(brands = """[{"b":"T","m":[]}]"""))
        rejected(minimal(brands = """[{"b":"T","m":[{"n":" ","y":[2020],"v":[{"f":"Petrol","cc":1000,"p":"THIRD_PARTY","s":"s"}]}]}]"""))
        rejected(minimal(brands = """[{"b":"T","m":[{"n":"M","y":[],"v":[{"f":"Petrol","cc":1000,"p":"THIRD_PARTY","s":"s"}]}]}]"""))
        rejected(minimal(brands = """[{"b":"T","m":[{"n":"M","y":[1800],"v":[{"f":"Petrol","cc":1000,"p":"THIRD_PARTY","s":"s"}]}]}]"""))
        rejected(minimal(brands = """[{"b":"T","m":[{"n":"M","y":[2020],"v":[]}]}]"""))
        rejected(minimal(brands = """[{"b":"T","m":[{"n":"M","y":[2020],"v":[{"f":"Petrol","cc":1000,"p":"MADE_UP","s":"s"}]}]}]"""))
        rejected(minimal(brands = """[{"b":"T","m":[{"n":"M","y":[2020],"v":[{"f":"Petrol","cc":20,"p":"THIRD_PARTY","s":"s"}]}]}]"""))
        rejected(minimal(brands = """[{"b":"T","m":[{"n":"M","y":[2020],"v":[{"f":" ","cc":1000,"p":"THIRD_PARTY","s":"s"}]}]}]"""))
        rejected(minimal(brands = """[{"b":"T","m":[{"n":"M","y":[2020],"v":[{"f":"Petrol","cc":1000,"p":"THIRD_PARTY","s":"s"}],"popularity":101}]}]"""))

        // Electric variants may use 0 cc (no displacement exists) while petrol may not be omitted by accident.
        assertNotNull(minimal(brands = """[{"b":"T","m":[{"n":"EV","y":[2020],"v":[{"f":"Electric","cc":0,"p":"THIRD_PARTY","s":"s"}]}]}]""").validatedForUpdate())

        // Duplicate stable IDs are rejected.
        rejected(minimal(brands = """[{"b":"T","m":[{"n":"M","y":[2020],"v":[{"f":"Petrol","cc":1000,"p":"THIRD_PARTY","s":"s"},{"f":"Petrol","cc":1000,"p":"THIRD_PARTY","s":"s"}]}]}]"""))
    }
}

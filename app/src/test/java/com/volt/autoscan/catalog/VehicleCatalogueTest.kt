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
}

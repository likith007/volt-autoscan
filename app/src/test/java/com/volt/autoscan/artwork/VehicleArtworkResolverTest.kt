package com.volt.autoscan.artwork

import com.volt.autoscan.R
import com.volt.autoscan.VehicleFuelKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Pure JVM tests for the original bundled artwork resolver; no network or images are loaded. */
class VehicleArtworkResolverTest {
    @Test fun identitySelectionFollowsSpecificBodyStyleSilhouetteDefaultOrder() {
        val none = VehicleArtworkResolver.resolve("", "", 0)
        assertEquals(ArtworkTier.DEFAULT, none.tier)
        assertEquals(R.drawable.vehicle_default, none.resId)

        val i20Pb = VehicleArtworkResolver.resolve("Hyundai", "i20 (PB)", 2011)
        assertEquals(ArtworkTier.SPECIFIC, i20Pb.tier)
        assertEquals("hyundai_i20_pb", i20Pb.key)
        assertEquals(R.drawable.vehicle_hyundai_i20_pb, i20Pb.resId)

        // Short i20 model name is matched to PB only inside its model-year window.
        assertEquals("hyundai_i20_pb", VehicleArtworkResolver.resolve("Hyundai", "i20", 2011).key)
        assertNotEquals("hyundai_i20_pb", VehicleArtworkResolver.resolve("Hyundai", "i20", 2022).key)

        val creta = VehicleArtworkResolver.resolve("Hyundai", "Creta", 2022, bodyStyleHint = "suv")
        assertEquals(ArtworkTier.SPECIFIC, creta.tier)
        assertEquals(R.drawable.vehicle_hyundai_creta, creta.resId)

        val nexon = VehicleArtworkResolver.resolve("Tata", "Nexon", 2022)
        assertEquals(ArtworkTier.SPECIFIC, nexon.tier)
        assertEquals("tata_nexon", nexon.key)

        val bodyHint = VehicleArtworkResolver.resolve("Unknown", "Mystery", 2020, bodyStyleHint = "suv")
        assertEquals(ArtworkTier.BODY_STYLE, bodyHint.tier)
        assertEquals(R.drawable.vehicle_suv, bodyHint.resId)

        val inferred = VehicleArtworkResolver.resolve("Unknown", "Mystery", 2020)
        assertEquals(ArtworkTier.SILHOUETTE, inferred.tier)
        assertEquals(R.drawable.vehicle_silhouette, inferred.resId)
    }

    @Test fun catalogueHintsAndKeywordsResolveBodyStylesWithoutBrandAssumptions() {
        val dzire = VehicleArtworkResolver.resolve("Maruti Suzuki", "Dzire", 2020)
        assertEquals(ArtworkTier.BODY_STYLE, dzire.tier)
        assertEquals(R.drawable.vehicle_sedan, dzire.resId)
        assertEquals("sedan", dzire.key)

        val electric = VehicleArtworkResolver.resolve(
            "Unknown", "Mystery EV", 2022, fuelKind = VehicleFuelKind.ELECTRIC,
        )
        assertEquals(ArtworkTier.BODY_STYLE, electric.tier)
        assertEquals(R.drawable.vehicle_ev, electric.resId)

        val pickup = VehicleArtworkResolver.resolve("Unknown", "Mystery Pickup", 2020)
        assertEquals(R.drawable.vehicle_pickup, pickup.resId)

        val unknownHint = VehicleArtworkResolver.resolve("Unknown", "Mystery", 2020, bodyStyleHint = "spaceship")
        assertEquals(ArtworkTier.SILHOUETTE, unknownHint.tier)
        assertEquals(R.drawable.vehicle_silhouette, unknownHint.resId)

        // A brand alone (no model) still resolves to a safe generic silhouette, never a fake model.
        val brandOnly = VehicleArtworkResolver.resolve("Hyundai", "", 0, bodyStyleHint = "hatchback")
        assertEquals(ArtworkTier.BODY_STYLE, brandOnly.tier)
        assertEquals(R.drawable.vehicle_hatchback, brandOnly.resId)
    }
}

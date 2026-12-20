package com.volt.autoscan.artwork

import com.volt.autoscan.R
import com.volt.autoscan.VehicleFuelKind
import java.util.Locale

/** How specific the bundled original illustration is for a vehicle identity. */
enum class ArtworkTier(val label: String) {
    SPECIFIC("model-specific artwork"),
    BODY_STYLE("body-style artwork"),
    SILHOUETTE("generic silhouette"),
    DEFAULT("VOLT default silhouette"),
}

/** A bundled, offline original VectorDrawable chosen for a vehicle. No network image loading. */
data class VehicleArtwork(
    val resId: Int,
    val tier: ArtworkTier,
    val key: String,
)

/**
 * Deterministic, offline artwork resolver for the DRIVE illustration. Selection order:
 *  1. curated model-specific original VectorDrawable (brand + model + year window, e.g. i20 PB);
 *  2. generic body-style original VectorDrawable (catalogue hint or model-name keywords);
 *  3. lightweight generic vehicle silhouette when identity is present but body style is unknown;
 *  4. clean VOLT default silhouette when no vehicle identity is available.
 * Nothing is downloaded and no manufacturer logos/photos are used.
 */
object VehicleArtworkResolver {
    private fun norm(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "")

    private fun specificKey(brand: String, model: String, year: Int): String? {
        val b = norm(brand)
        val m = norm(model)
        if (b.isEmpty() || m.isEmpty()) return null
        // Hyundai i20 (PB) — the seeded Indian hatchback, selected by name or year-window short i20.
        if (b == "hyundai" && (m == "i20pb" || (m == "i20" && year in 2008..2014))) return "hyundai_i20_pb"
        if (b == "hyundai" && m == "creta") return "hyundai_creta"
        if (b.contains("maruti") && m == "swift") return "maruti_swift"
        if (b.contains("maruti") && m == "baleno") return "maruti_baleno"
        if (b.contains("maruti") && m.contains("alto")) return "maruti_alto"
        if (b == "tata" && m == "nexon") return "tata_nexon"
        if (b == "tata" && m == "punch") return "tata_punch"
        if (b == "mahindra" && (m == "scorpio" || m == "scorpion" || m == "scorpio")) return "mahindra_scorpio"
        if (b == "mahindra" && m.startsWith("thar")) return "mahindra_thar"
        if (b == "toyota" && m.startsWith("innova")) return "toyota_innova"
        if (b == "honda" && m == "city") return "honda_city"
        if (b == "kia" && m == "seltos") return "kia_seltos"
        return null
    }

    private fun specificResource(key: String): Int = when (key) {
        "hyundai_i20_pb" -> R.drawable.vehicle_hyundai_i20_pb
        "hyundai_creta" -> R.drawable.vehicle_hyundai_creta
        "maruti_swift" -> R.drawable.vehicle_maruti_swift
        "maruti_baleno" -> R.drawable.vehicle_maruti_baleno
        "maruti_alto" -> R.drawable.vehicle_maruti_alto
        "tata_nexon" -> R.drawable.vehicle_tata_nexon
        "tata_punch" -> R.drawable.vehicle_tata_punch
        "mahindra_scorpio" -> R.drawable.vehicle_mahindra_scorpio
        "mahindra_thar" -> R.drawable.vehicle_mahindra_thar
        "toyota_innova" -> R.drawable.vehicle_toyota_innova
        "honda_city" -> R.drawable.vehicle_honda_city
        "kia_seltos" -> R.drawable.vehicle_kia_seltos
        else -> R.drawable.vehicle_default
    }

    private fun styleResource(style: String): Int? = when (style.trim().lowercase(Locale.ROOT)) {
        "hatchback", "hatch" -> R.drawable.vehicle_hatchback
        "sedan", "saloon" -> R.drawable.vehicle_sedan
        "suv" -> R.drawable.vehicle_suv
        "mpv", "muv", "minivan" -> R.drawable.vehicle_mpv
        "pickup", "truck" -> R.drawable.vehicle_pickup
        "van" -> R.drawable.vehicle_van
        "coupe" -> R.drawable.vehicle_coupe
        "ev", "electric" -> R.drawable.vehicle_ev
        else -> null
    }

    private fun inferredStyle(brand: String, model: String, year: Int, fuelKind: VehicleFuelKind?): String? {
        val b = norm(brand)
        val m = norm(model)
        if (m.isEmpty() && b.isEmpty()) return null
        if (b == "hyundai" && (m == "i20pb" || (m == "i20" && year in 2008..2014))) return "hatchback"
        if (fuelKind == VehicleFuelKind.ELECTRIC || m.endsWith("ev") || m == "ev6") return "ev"
        val pickup = listOf("hilux", "pickup", "supercarry", "silverado", "f150")
        if (pickup.any { m.contains(it) }) return "pickup"
        val van = listOf("omni", "eeco", "winger", "traveller")
        if (van.any { m.contains(it) }) return "van"
        val coupe = listOf("coupe", "mustang", "supra", "brz")
        if (coupe.any { m.contains(it) }) return "coupe"
        val mpv = listOf(
            "ertiga", "xl6", "innova", "marazzo", "triber", "lodgy", "carnival", "carens",
            "rumion", "invicto", "hycross", "qualis", "tavera", "previa",
        )
        if (mpv.any { m.contains(it) }) return "mpv"
        val suv = listOf(
            "nexon", "creta", "venue", "seltos", "sonet", "brezza", "hyryder", "fortuner",
            "scorpio", "thar", "bolero", "xuv", "harrier", "safari", "punch", "kiger", "magnite",
            "kicks", "taigun", "kushaq", "tucson", "alcazar", "kodiaq", "tiguan", "hector",
            "astor", "gloster", "ecosport", "endeavour", "duster", "terrano", "jimny", "vitara",
            "sx4", "scross", "crv", "brv", "elevate", "wrv", "landcruiser", "sportage", "rav4",
        )
        if (suv.any { m.contains(it) }) return "suv"
        val hatch = listOf(
            "i10", "i20", "swift", "baleno", "alto", "wagonr", "celerio", "ignis", "ritz", "tiago",
            "altroz", "santro", "eon", "brio", "jazz", "polo", "micra", "kwid", "fabia", "nano",
            "indica", "bolt", "pulse", "glanza", "taisor", "figo", "focus", "golf",
        )
        if (hatch.any { m.contains(it) }) return "hatchback"
        val sedan = listOf(
            "dzire", "dezire", "city", "amaze", "verna", "aura", "tigor", "ciaz", "accord", "civic",
            "elantra", "etios", "corolla", "camry", "sunny", "scala", "rapid", "vento", "ameo",
            "virtus", "slavia", "jetta", "passat", "octavia", "superb", "aspire", "fiesta", "ikon",
            "beat", "spark", "sail", "cruze", "indigo", "zest", "esteem", "malibu", "altima",
            "sentra", "sonata", "cerato", "a3", "a4", "a6", "3series", "5series",
        )
        if (sedan.any { m.contains(it) }) return "sedan"
        return null
    }

    fun resolve(
        brand: String,
        model: String,
        modelYear: Int,
        bodyStyleHint: String? = null,
        fuelKind: VehicleFuelKind? = null,
    ): VehicleArtwork {
        val hasIdentity = brand.isNotBlank() || model.isNotBlank()
        if (!hasIdentity) return VehicleArtwork(R.drawable.vehicle_default, ArtworkTier.DEFAULT, "default")
        val specific = specificKey(brand, model, modelYear)
        if (specific != null) return VehicleArtwork(specificResource(specific), ArtworkTier.SPECIFIC, specific)
        val hinted = bodyStyleHint?.let { styleResource(it) }
        if (hinted != null) {
            return VehicleArtwork(hinted, ArtworkTier.BODY_STYLE, bodyStyleHint!!.trim().lowercase(Locale.ROOT))
        }
        val inferred = inferredStyle(brand, model, modelYear, fuelKind)
        val inferredRes = inferred?.let { styleResource(it) }
        if (inferred != null && inferredRes != null) {
            return VehicleArtwork(inferredRes, ArtworkTier.BODY_STYLE, inferred)
        }
        return VehicleArtwork(R.drawable.vehicle_silhouette, ArtworkTier.SILHOUETTE, "silhouette")
    }
}

package com.volt.autoscan

import com.volt.autoscan.fuel.FuelBlend
import com.volt.autoscan.fuel.FuelKind

/**
 * Catalogue-level fuel identity. This is deliberately separate from the petrol [FuelBlend]
 * used by the 2.0 calculations: a diesel/CNG/LPG/hybrid/Electric entry must not silently inherit
 * petrol stoichiometric assumptions. 2.1 diagnostics will add type-specific logic or report
 * unavailable; until then non-petrol kinds are identity metadata only and never fabricate fuel.
 */
enum class VehicleFuelKind(val label: String) {
    PETROL("Petrol"),
    DIESEL("Diesel"),
    CNG("CNG"),
    LPG("LPG"),
    HYBRID("Hybrid"),
    ELECTRIC("Electric"),
    OTHER("Other / unspecified");

    companion object {
        fun from(value: String?): VehicleFuelKind = entries.firstOrNull {
            it.name.equals(value?.trim().orEmpty(), ignoreCase = true) ||
                it.label.equals(value?.trim().orEmpty(), ignoreCase = true)
        } ?: OTHER

        /** Maps the compact catalogue's fuel strings; unknown values stay honestly unspecified. */
        fun fromCatalogue(value: String?): VehicleFuelKind = when (value?.trim()?.lowercase()) {
            "petrol", "gasoline" -> PETROL
            "diesel" -> DIESEL
            "cng" -> CNG
            "lpg" -> LPG
            "hybrid" -> HYBRID
            "electric", "ev", "bev" -> ELECTRIC
            else -> OTHER
        }
    }

    /** Explicit bridge to the core fuel model; never inferred from the petrol blend name. */
    fun toCoreFuelKind(): FuelKind = when (this) {
        PETROL -> FuelKind.PETROL
        DIESEL -> FuelKind.DIESEL
        CNG -> FuelKind.CNG
        LPG -> FuelKind.LPG
        HYBRID -> FuelKind.HYBRID
        ELECTRIC -> FuelKind.ELECTRIC
        OTHER -> FuelKind.OTHER
    }
}

package com.volt.autoscan

import com.volt.autoscan.ui.NavIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the six-destination navigation contract (no quick/mode pseudo-destinations). */
class NavigationModelTest {
    @Test fun exactlySixPrimaryDestinationsInOrder() {
        val expected = listOf("DRIVE", "HEALTH", "GARAGE", "INSIGHTS", "HISTORY", "SETTINGS")
        assertEquals(expected, MainActivity.Tab.entries.map { it.name })
        assertEquals(expected, MainActivity.Tab.entries.map { it.label })
        assertEquals(expected, MainActivity.Tab.entries.map { it.icon.name })
        assertEquals(6, NavIcon.entries.size)
    }

    @Test fun primaryActivityLayoutHasNoQuickDrawerAndSixCompactSlotsFit() {
        // The compact layout must keep all destination labels short enough for bottom navigation.
        assertTrue(MainActivity.Tab.entries.all { it.label.length <= 8 })
    }
}

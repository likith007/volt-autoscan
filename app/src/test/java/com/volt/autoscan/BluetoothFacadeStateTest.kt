package com.volt.autoscan

import com.volt.autoscan.obdlink.BluetoothFacade
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothFacadeStateTest {
    @Test
    fun transitionalAdapterStatesAreDetected() {
        // STATE_TURNING_ON, STATE_TURNING_OFF, BLE_TURNING_ON (observed on the K2501 ROM), BLE_TURNING_OFF
        for (state in intArrayOf(11, 13, 14, 16)) {
            assertTrue("state $state should be transitional", BluetoothFacade.isTransitionalState(state))
        }
    }

    @Test
    fun settledAdapterStatesAreNotTransitional() {
        // STATE_OFF, STATE_ON, STATE_BLE_ON and unrelated values
        for (state in intArrayOf(10, 12, 15, 0, -1, 99)) {
            assertFalse("state $state should not be transitional", BluetoothFacade.isTransitionalState(state))
        }
    }
}

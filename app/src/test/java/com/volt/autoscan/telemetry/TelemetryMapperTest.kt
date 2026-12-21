package com.volt.autoscan

import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.fuel.Confidence
import com.volt.autoscan.fuel.FaultSeverity
import com.volt.autoscan.fuel.FuelBlend
import com.volt.autoscan.fuel.FuelCalculator
import com.volt.autoscan.fuel.HealthArea
import com.volt.autoscan.fuel.LoopStatus
import com.volt.autoscan.obd.DtcScanResult
import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.PidCatalog
import com.volt.autoscan.obd.Provenance
import com.volt.autoscan.obd.Reliability
import com.volt.autoscan.obd.SensorPriority
import com.volt.autoscan.obd.SensorRecord
import com.volt.autoscan.telemetry.AlertEvaluator
import com.volt.autoscan.telemetry.AlertLevel
import com.volt.autoscan.telemetry.AlertThresholds
import com.volt.autoscan.telemetry.AlertTracker
import com.volt.autoscan.telemetry.DisplayFormat
import com.volt.autoscan.telemetry.DtcMapper
import com.volt.autoscan.telemetry.HealthMapper
import com.volt.autoscan.telemetry.SettingsValidator
import com.volt.autoscan.telemetry.TelemetryMapper
import com.volt.autoscan.theme.VoltPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryMapperTest {
    private fun m(pid: Int, value: Double?, ts: Long, reliability: Reliability = Reliability.WORKING) = Measurement(
        pid = pid, name = PidCatalog.name(pid), value = value, unit = PidCatalog.get(pid)?.unit ?: "",
        source = "ELM327 Mode 01", timestampMs = ts, reliability = reliability,
        priority = PidCatalog.priority(pid), provenance = if (reliability == Reliability.WORKING) Provenance.ECU_MEASURED else Provenance.UNAVAILABLE,
    )

    @Test fun freshWorkingMeasurementsBecomeUsable() {
        val now = 10_000L
        val map = mapOf(
            0x0C to m(0x0C, 1800.0, now - 300),
            0x0D to m(0x0D, 42.0, now - 500),
            0x05 to m(0x05, 86.0, now - 4_000), // SLOW allows 15 s
            0x5E to m(0x5E, 2.4, now - 800),
        )
        val u = TelemetryMapper.usable(map, now)
        assertEquals(1800.0, u.value(0x0C)!!, 0.0)
        assertEquals(42.0, u.value(0x0D)!!, 0.0)
        assertEquals(86.0, u.value(0x05)!!, 0.0)
        assertTrue(u.staleKeys.isEmpty())
        val inputs = TelemetryMapper.toFuelInputs(u)
        assertEquals(1800.0, inputs.rpm!!, 0.0)
        assertEquals(2.4, inputs.fuelRateLph!!, 0.0)
        assertEquals(86.0, inputs.coolantC!!, 0.0)
    }

    @Test fun staleAndUnreliableValuesAreExcludedAndReported() {
        val now = 100_000L
        val map = mapOf(
            0x0C to m(0x0C, 900.0, now - 2_501), // FAST stale by 1 ms
            0x0D to m(0x0D, 0.0, now - 1_000, Reliability.UNRELIABLE), // unreliable speed
            0x10 to m(0x10, null, now - 100), // no value
            0x05 to m(0x05, 90.0, now - 5_000), // MEDIUM priority still fresh
            0x05 + 100 to m(0x05 + 100, 1.0, now - 1),
        )
        val u = TelemetryMapper.usable(map, now)
        assertNull(u.value(0x0C))
        assertNull(u.value(0x0D)) // unreliable speed is never treated as 0 km/h parked
        assertNull(u.value(0x10))
        assertEquals(90.0, u.value(0x05)!!, 0.0)
        assertEquals(setOf("rpm", "speed", "maf"), u.staleKeys)
        // Stale sensors downgrade fuel-result confidence and are noted, not silently ignored.
        val inputs = TelemetryMapper.toFuelInputs(u)
        assertEquals(setOf("rpm", "speed", "maf"), inputs.staleSensorKeys)
        val result = FuelCalculator.calculate(inputs, AppSettings().fuelAssumptions())
        assertEquals(com.volt.autoscan.fuel.Confidence.NONE, result.confidence)
    }

    @Test fun zeroIsAValidFreshValueButFutureTimestampsAreRejected() {
        val now = 50_000L
        val ok = TelemetryMapper.usable(mapOf(0x0D to m(0x0D, 0.0, now - 100)), now)
        assertEquals(0.0, ok.value(0x0D)!!, 0.0)
        val future = TelemetryMapper.usable(mapOf(0x0D to m(0x0D, 0.0, now + 10)), now)
        assertNull(future.value(0x0D))
        assertTrue("speed" in future.staleKeys)
    }

    @Test fun fuelSystemStatusMapsToLoopStatus() {
        assertEquals(LoopStatus.CLOSED_LOOP, TelemetryMapper.loopStatus(2.0))
        assertEquals(LoopStatus.OPEN_LOOP, TelemetryMapper.loopStatus(1.0))
        assertEquals(LoopStatus.OPEN_LOOP, TelemetryMapper.loopStatus(4.0))
        assertEquals(LoopStatus.OPEN_LOOP, TelemetryMapper.loopStatus(8.0))
        assertEquals(LoopStatus.UNKNOWN, TelemetryMapper.loopStatus(0.0))
        assertEquals(LoopStatus.UNKNOWN, TelemetryMapper.loopStatus(null))
    }

    @Test fun driveLockUsesFreshSpeedOnly() {
        val now = 20_000L
        val parked = TelemetryMapper.driveLock(mapOf(0x0D to m(0x0D, 0.0, now - 500)), now)
        assertFalse(parked.locked)
        assertTrue(parked.allowsTextEntry)
        val moving = TelemetryMapper.driveLock(mapOf(0x0D to m(0x0D, 12.0, now - 500)), now)
        assertTrue(moving.locked)
        val noSpeed = TelemetryMapper.driveLock(emptyMap(), now)
        assertTrue(noSpeed.locked)
        assertTrue(noSpeed.reason.contains("unknown"))
        // Speed older than 3 s is stale even though FAST freshness is 2.5 s (belt and braces).
        val stale = TelemetryMapper.driveLock(mapOf(0x0D to m(0x0D, 0.0, now - 3_000)), now)
        assertTrue(stale.locked)
        val unreliable = TelemetryMapper.driveLock(mapOf(0x0D to m(0x0D, 0.0, now - 100, Reliability.UNRELIABLE)), now)
        assertTrue(unreliable.locked)
        // Live telemetry/alerts/mode switching stay available in every state.
        assertTrue(moving.allowsLiveTelemetry && moving.allowsPassiveAlerts && moving.allowsSimpleModeSwitch)
        assertTrue(noSpeed.allowsLiveTelemetry)
    }

    @Test fun healthMapperUsesOnlyUsableDataAndMapsCategories() {
        assertEquals(HealthArea.ENGINE, HealthMapper.area("Engine / Ignition"))
        assertEquals(HealthArea.FUEL_SYSTEM, HealthMapper.area("Fuel & Air"))
        assertEquals(HealthArea.FUEL_SYSTEM, HealthMapper.area("Emissions"))
        assertEquals(HealthArea.COOLING, HealthMapper.area("Cooling"))
        assertEquals(HealthArea.CHARGING, HealthMapper.area("Charging / Electrical"))
        assertEquals(HealthArea.UNCLASSIFIED, HealthMapper.area("Transmission"))
        assertEquals(FaultSeverity.CRITICAL, HealthMapper.severity("critical"))
        assertEquals(FaultSeverity.MEDIUM, HealthMapper.severity("WARNING"))
        assertEquals(FaultSeverity.UNKNOWN, HealthMapper.severity("weird"))

        val now = 50_000L
        val records = listOf(
            DtcRecordEntity(
                scanId = 1, timestampMs = 40_000, code = "P0562", description = "System Voltage Low",
                category = "Charging / Electrical", severity = "WARNING", status = "Stored", known = true,
            ),
            DtcRecordEntity(
                scanId = 1, timestampMs = 40_000, code = "P1A2B", description = "Description not available in local verified database",
                category = "Unknown", severity = "UNKNOWN", status = "Stored", known = false,
            ),
        )
        val sensors = listOf(
            SensorRecord(0x05, "Coolant", "°C", Reliability.WORKING, true),
            SensorRecord(0x42, "Voltage", "V", Reliability.WORKING, true),
            SensorRecord(0x0C, "RPM", "rpm", Reliability.WORKING, true),
            SensorRecord(0x0D, "Speed", "km/h", Reliability.WORKING, true),
            SensorRecord(0x10, "MAF", "g/s", Reliability.UNRELIABLE, true),
            SensorRecord(0x5E, "Fuel rate", "L/h", Reliability.UNSUPPORTED, false),
        )
        val usable = TelemetryMapper.usable(
            mapOf(
                0x0C to m(0x0C, 900.0, now - 200),
                0x0D to m(0x0D, 0.0, now - 200),
                0x05 to m(0x05, 88.0, now - 1_000),
                0x42 to m(0x42, 14.1, now - 2_000),
                0x06 to m(0x06, 1.0, now - 1_000),
                0x07 to m(0x07, 2.0, now - 1_000),
            ),
            now,
        )
        val a = HealthMapper.compute(usable, sensors, records, dtcScanAvailable = true, fuelAvailable = true)
        assertNotNull(a)
        assertEquals(5, a.categories.size)
        assertTrue(a.overall < 100)
        // Unknown code is not attributed to a category and lowers confidence.
        assertTrue(a.notes.any { it.contains("not attributed") })
        assertTrue(a.confidencePercent in 1..92)
        // Unsupported sensors never reduce the sensor score beyond the unreliable penalty.
        assertTrue(a.categories.first { it.area == HealthArea.SENSOR_RELIABILITY }.factors.any { it.contains("4 working, 1 unreliable") })
    }

    @Test fun healthMapperCriticalCoolantCapsScore() {
        val now = 90_000L
        val usable = TelemetryMapper.usable(
            mapOf(
                0x0C to m(0x0C, 1500.0, now - 100),
                0x0D to m(0x0D, 60.0, now - 100),
                0x05 to m(0x05, 121.0, now - 1_000),
                0x42 to m(0x42, 14.2, now - 1_000),
            ),
            now,
        )
        val sensors = listOf(
            SensorRecord(0x05, "Coolant", "°C", Reliability.WORKING, true),
            SensorRecord(0x42, "Voltage", "V", Reliability.WORKING, true),
        )
        val a = HealthMapper.compute(usable, sensors, emptyList(), dtcScanAvailable = true, fuelAvailable = true)
        assertTrue(a.overall <= 40)
        assertTrue(a.criticalFaults.any { it.contains("121.0") })
    }

    @Test fun dtcMapperPreservesUnknownCodeAndFreezeFrame() {
        val ff = Measurement(
            pid = 0x0C, name = "Engine speed", value = 1850.0, unit = "rpm", source = "Mode 02",
            timestampMs = 5_000, reliability = Reliability.WORKING, raw = "42 0C 00 1C E4", priority = SensorPriority.FAST,
        )
        val scan = DtcScanResult(
            stored = listOf("P0300", "P1A2B"), pending = listOf("P0171"), permanent = listOf("P0300"),
            freezeFrameAvailable = true, freezeFrame = mapOf(0x0C to ff), warnings = listOf("Mode 0A: ok"),
        )
        val out = DtcMapper.build(scan, 9_000)
        assertEquals(2, out.storedCount)
        assertEquals(1, out.pendingCount)
        assertEquals(1, out.permanentCount)
        assertEquals(4, out.records.size)
        val unknown = out.records.first { it.code == "P1A2B" }
        assertFalse(unknown.known)
        assertEquals("UNKNOWN", unknown.severity)
        assertTrue(unknown.description.contains("not available"))
        val misfire = out.records.first { it.code == "P0300" && it.status == "Stored" }
        assertEquals("CRITICAL", misfire.severity)
        assertTrue(misfire.likelyCauses.isNotBlank())
        assertEquals(listOf("Stored", "Stored", "Pending", "Permanent"), out.records.map { it.status })
        assertNotNull(out.freezeFrameText)
        assertTrue(out.freezeFrameText!!.contains("RPM 1850 rpm"))
        assertEquals("Mode 0A: ok", out.warnings)
    }

    @Test fun dtcMapperWithoutFreezeFrameOrWarnings() {
        val out = DtcMapper.build(DtcScanResult(emptyList(), emptyList(), emptyList(), false, emptyMap()), 1)
        assertNull(out.freezeFrameText)
        assertTrue(out.records.isEmpty())
        assertEquals("", out.warnings)
        assertEquals(false, out.freezeFrameAvailable)
    }
}

class AlertsAndSettingsTest {
    private fun m(pid: Int, value: Double, ts: Long) = Measurement(
        pid = pid, name = PidCatalog.name(pid), value = value, unit = PidCatalog.get(pid)?.unit ?: "",
        source = "test", timestampMs = ts, reliability = Reliability.WORKING, priority = PidCatalog.priority(pid),
    )

    @Test fun coolantVoltageAndRpmAlertsRespectThresholdsAndEngineState() {
        val now = 10_000L
        val verified = AlertThresholds(coolantWarnC = 100.0, coolantCriticalC = 105.0, rpmHigh = 5500.0)
        // Unverified defaults never invent coolant/RPM alarms.
        val unverified = AlertThresholds()
        assertTrue(AlertEvaluator.evaluate(TelemetryMapper.usable(mapOf(0x05 to m(0x05, 121.0, now - 1000)), now), unverified, true).isEmpty())
        assertTrue(AlertEvaluator.evaluate(TelemetryMapper.usable(mapOf(0x0C to m(0x0C, 6100.0, now - 100)), now), unverified, true).isEmpty())
        val hot = TelemetryMapper.usable(mapOf(0x05 to m(0x05, 121.0, now - 1_000), 0x0C to m(0x0C, 900.0, now - 100)), now)
        val alerts = AlertEvaluator.evaluate(hot, verified, engineRunning = true)
        val coolant = alerts.first { it.key == "coolant_critical" }
        assertEquals(AlertLevel.CRITICAL, coolant.level)
        assertTrue(coolant.message.contains("121.0"))
        // No warning duplicate when critical threshold reached.
        assertFalse(alerts.any { it.key == "coolant_high" })

        val warm = TelemetryMapper.usable(mapOf(0x05 to m(0x05, 103.0, now - 1_000)), now)
        assertEquals(listOf("coolant_high"), AlertEvaluator.evaluate(warm, verified, true).map { it.key })

        val normal = TelemetryMapper.usable(mapOf(0x05 to m(0x05, 88.0, now - 1_000)), now)
        assertTrue(AlertEvaluator.evaluate(normal, verified, true).isEmpty())

        val lowV = TelemetryMapper.usable(mapOf(0x42 to m(0x42, 11.7, now - 1_000)), now)
        assertTrue(AlertEvaluator.evaluate(lowV, verified, engineRunning = true).any { it.key == "voltage_low" })
        val boundaryV = TelemetryMapper.usable(mapOf(0x42 to m(0x42, 11.8, now - 1_000)), now)
        assertTrue(AlertEvaluator.evaluate(boundaryV, verified, engineRunning = true).none { it.key == "voltage_low" })
        // With engine not confirmed running, low voltage is NOT alerted as a charging fault.
        assertTrue(AlertEvaluator.evaluate(lowV, verified, engineRunning = false).isEmpty())
        assertTrue(AlertEvaluator.evaluate(lowV, verified, engineRunning = null).isEmpty())
        val highV = TelemetryMapper.usable(mapOf(0x42 to m(0x42, 15.6, now - 1_000)), now)
        assertTrue(AlertEvaluator.evaluate(highV, verified, engineRunning = true).any { it.key == "voltage_high" })

        val highRpm = TelemetryMapper.usable(mapOf(0x0C to m(0x0C, 6100.0, now - 100)), now)
        assertTrue(AlertEvaluator.evaluate(highRpm, verified, true).any { it.key == "rpm_high" })
    }

    @Test fun criticalDtcProducesCriticalAlertAndSortsFirst() {
        val now = 10_000L
        val hot = TelemetryMapper.usable(mapOf(0x05 to m(0x05, 103.0, now - 100)), now)
        val rec = DtcRecordEntity(
            scanId = 1, timestampMs = 1, code = "P0300", description = "Random / Multiple Cylinder Misfire Detected",
            category = "Engine / Ignition", severity = "CRITICAL", status = "Stored", known = true,
        )
        val thresholds = AlertThresholds(coolantWarnC = 100.0, coolantCriticalC = 105.0, rpmHigh = 5500.0)
        val alerts = AlertEvaluator.evaluate(hot, thresholds, true, listOf(rec))
        assertEquals(AlertLevel.CRITICAL, alerts.first().level)
        assertEquals("dtc_P0300", alerts.first().key)
        // Unknown codes never produce guessed critical alerts.
        val unknown = rec.copy(code = "P1A2B", known = false, severity = "UNKNOWN")
        assertTrue(AlertEvaluator.evaluate(hot, thresholds, true, listOf(unknown)).none { it.key.startsWith("dtc_") })
    }

    @Test fun alertTrackerIsEdgeTriggeredWithHoldWindow() {
        val tracker = AlertTracker(holdMs = 5_000)
        val a = com.volt.autoscan.telemetry.ActiveAlert("coolant_high", "t", "m", AlertLevel.WARNING)
        assertEquals(listOf(a), tracker.update(listOf(a), 1_000))
        assertTrue(tracker.update(listOf(a), 2_000).isEmpty()) // still active, no repeat
        assertTrue(tracker.update(emptyList(), 3_000).isEmpty())
        // Within hold window reappearing does not re-trigger.
        assertTrue(tracker.update(listOf(a), 5_000).isEmpty())
        assertEquals(setOf("coolant_high"), tracker.activeKeys())
        // After hold expiry without the condition, the next occurrence triggers again.
        tracker.update(emptyList(), 11_000)
        assertTrue(tracker.activeKeys().isEmpty())
        assertEquals(listOf(a), tracker.update(listOf(a), 12_000))
    }

    @Test fun displayFormatNeverInvokesFabricatedNumbers() {
        val unavailable = FuelCalculator.calculate(com.volt.autoscan.fuel.FuelInputs(), AppSettings().fuelAssumptions())
        assertEquals("--", DisplayFormat.fuelValue(unavailable, null))
        assertEquals("UNAVAILABLE", DisplayFormat.provenanceLabel(unavailable))
        assertEquals("--", DisplayFormat.kmPerL(null))
        assertEquals("--", DisplayFormat.lPer100(null))
        assertEquals("--", DisplayFormat.kmPerL(Double.NaN))
        assertEquals("12.3", DisplayFormat.kmPerL(12.34))
        assertEquals("1:05", DisplayFormat.duration(65.0))
        assertEquals("1:01:05", DisplayFormat.duration(3665.0))
        assertEquals("--", DisplayFormat.duration(-1.0))
        assertEquals(Confidence.NONE, unavailable.confidence)
    }

    @Test fun settingsValidationAndBackupRoundTrip() {
        assertTrue(SettingsValidator.validDisplacement(1197.0))
        assertFalse(SettingsValidator.validDisplacement(0.0))
        assertTrue(SettingsValidator.validVe(0.85))
        assertFalse(SettingsValidator.validVe(1.5))
        assertTrue(SettingsValidator.validCalibration(1.1))
        assertFalse(SettingsValidator.validCalibration(2.0))

        val s = AppSettings().copy(
            vehicleName = "Test car", displacementCc = 1500.0, cylinders = 3, fuelBlend = FuelBlend.E20,
            volumetricEfficiency = 0.85, calibrationFactor = 1.05, fuelPricePerLitre = 105.5,
            currencySymbol = "₹", themeMode = ThemeMode.STEALTH, railSide = RailSide.LEFT, gaugeMaxLph = 40.0,
            coolantWarnC = 98.0, coolantCriticalC = 112.0, voltageLowV = 12.0, voltageHighV = 15.0, rpmHigh = 6000.0,
        )
        val restored = BackupSettings.applyMap(AppSettings(), BackupSettings.toMap(s))
        assertEquals(s.vehicleName, restored.vehicleName)
        assertEquals(s.fuelBlend, restored.fuelBlend)
        assertEquals(ThemeMode.STEALTH, restored.themeMode)
        assertEquals(RailSide.LEFT, restored.railSide)
        assertEquals(s.volumetricEfficiency, restored.volumetricEfficiency, 0.0)
        assertEquals(s.calibrationFactor, restored.calibrationFactor, 0.0)
        assertEquals(s.rpmHigh, restored.rpmHigh, 0.0)
        // Adapter reconnect fields are deliberately not part of backup settings.
        assertNull(restored.lastAdapterAddress)

        // Invalid entries are ignored, not applied.
        val bad = BackupSettings.applyMap(AppSettings(), mapOf(
            BackupSettings.KEY_VE to "5.0", BackupSettings.KEY_THEME to "DISCO", BackupSettings.KEY_GAUGE_MAX to "abc",
            BackupSettings.KEY_COOLANT_WARN to "99", BackupSettings.KEY_COOLANT_CRIT to "95", // inverted → auto-corrected
            BackupSettings.KEY_VOLTAGE_LOW to "12.0", BackupSettings.KEY_VOLTAGE_HIGH to "11.0",
            "unknown_key" to "ignored",
        ))
        assertEquals(0.82, bad.volumetricEfficiency, 0.0)
        assertEquals(ThemeMode.NIGHT, bad.themeMode)
        assertEquals(30.0, bad.gaugeMaxLph, 0.0)
        assertEquals(99.0, bad.coolantWarnC, 0.0)
        assertEquals(104.0, bad.coolantCriticalC, 0.0)
        assertEquals(13.0, bad.voltageHighV, 0.0)
    }

    @Test fun stealthPaletteUsesFixedObsidianSapphireAndNoBrightWhite() {
        val stealth = VoltPalette.StealthDimmed
        assertTrue(stealth.stealthDimmed)
        assertFalse(VoltPalette.Night.stealthDimmed)
        assertFalse(VoltPalette.Day.stealthDimmed)
        assertTrue(VoltPalette.Day.isLight)
        assertEquals("STEALTH", stealth.name)
        // Exact Royal Obsidian palette contract: #030508 canvas + muted Deep Sapphire #1E3A8A.
        assertEquals(0xFF030508.toInt(), stealth.background)
        assertEquals(0xFF1E3A8A.toInt(), stealth.accent)
        assertEquals(0xFF02050B.toInt(), VoltPalette.Night.background)
        assertEquals(0xFF0D192E.toInt(), VoltPalette.Night.surface)
        assertEquals(0xFF2B4A78.toInt(), VoltPalette.Night.outline)
        assertEquals(0xFFD4AF37.toInt(), VoltPalette.Night.accent)
        assertEquals(0xFF38BDF8.toInt(), VoltPalette.SapphireNight.accent)
        assertEquals(0xFFF1F5F9.toInt(), VoltPalette.Day.background)
        assertEquals(0xFFCBD5E1.toInt(), VoltPalette.Day.outline)
        // STEALTH must not contain bright white anywhere (all channels below pure white threshold).
        val colors = intArrayOf(
            stealth.background, stealth.surface, stealth.surfaceAlt, stealth.textPrimary,
            stealth.textSecondary, stealth.accent, stealth.accentSoft, stealth.ok, stealth.warning,
            stealth.critical, stealth.track, stealth.outline,
        )
        for (c in colors) {
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            assertTrue("STEALTH colour #${Integer.toHexString(c)} is too bright", maxOf(r, g, b) < 0xF0)
        }
        assertFalse(VoltPalette.contrastRatio(stealth.textPrimary, stealth.background) < 1.0)
    }
}

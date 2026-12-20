package com.volt.autoscan.obd

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsToolsTest {
    @Test fun benchmarkMeasuresSuccessesTimeoutsAndLatency() = runTest {
        var now = 0L
        val transport = FakeObdTransport(nowMs = { now }, handler = { cmd ->
            now += 100L
            when (cmd) {
                "010C" -> FakeObdTransport.FakeResponse("41 0C 1A F8")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        })
        transport.open()
        val client = Elm327Client(transport, clock = { now })
        val result = AdapterBenchmark.run(client, clock = { now }, budgetMs = 10_000L, maxCommands = 5)
        assertEquals(5, result.attempted)
        assertEquals(5, result.successful)
        assertEquals(0, result.failed)
        assertEquals(100L, result.averageLatencyMs)
        assertEquals(500L, result.durationMs)
        assertEquals(10.0, result.commandsPerSecond, 0.001)
        assertTrue(result.completed)
    }

    @Test fun benchmarkCountsFailedRequestsInsteadOfInvetingSuccess() = runTest {
        var now = 0L
        val transport = FakeObdTransport(nowMs = { now }, handler = { cmd ->
            now += 50L
            when (cmd) {
                "010C" -> FakeObdTransport.FakeResponse("?")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        })
        transport.open()
        val client = Elm327Client(transport, clock = { now })
        val result = AdapterBenchmark.run(client, clock = { now }, budgetMs = 300L, maxCommands = 3)
        assertEquals(3, result.attempted)
        assertEquals(0, result.successful)
        assertEquals(3, result.failed)
        assertTrue(result.statusCounts.containsKey("UNSUPPORTED_COMMAND"))
    }

    @Test fun terminalAllowsReadOnlyQueriesAndBlocksClearingSettingsAndActuation() {
        val allowed = listOf("010C", "03", "07", "0A", "0902", "22F190", "21F200", "ATI", "ATRV", "ATDP", "ATDPN")
        for (cmd in allowed) assertTrue("$cmd should be allowed", RawTerminalPolicy.inspect(cmd).allowed)
        val blocked = listOf(
            "", "04", "080100", "2F", "31", "ATZ", "ATWS", "ATD", "ATPP", "STI", "010C;03", "01", "ZZZZ", "ATMA",
            "ATE0", "ATH1", "ATS1", "ATL0", "ATSH7E0", "ATSP6", "ATST0A", "ATCAF0", "ATCFC0",
        )
        for (cmd in blocked) assertFalse("$cmd should be blocked", RawTerminalPolicy.inspect(cmd).allowed)
        assertEquals("03", RawTerminalPolicy.inspect(" 03 ").normalized)
        assertTrue(RawTerminalPolicy.inspect("04").reason!!.contains("guarded Clear"))
    }

    @Test fun formulaEvaluatorHandlesPrecedenceBytesAndErrors() {
        assertEquals(15.0, FormulaEvaluator.evaluate("A*256+B", intArrayOf(0, 15))!!, 0.0001)
        assertEquals(12.5, FormulaEvaluator.evaluate("(A+B)/2", intArrayOf(10, 15))!!, 0.0001)
        assertEquals(-5.0, FormulaEvaluator.evaluate("A-40", intArrayOf(35))!!, 0.0001)
        assertNull(FormulaEvaluator.evaluate("C+1", intArrayOf(1, 2)))
        assertNull(FormulaEvaluator.evaluate("A/0", intArrayOf(1)))
        assertNull(FormulaEvaluator.evaluate("A+", intArrayOf(1)))
        assertNotNull(FormulaEvaluator.validate("A+*B"))
        assertNull(FormulaEvaluator.validate("A*256+B"))
        assertNotNull(FormulaEvaluator.validate(""))
    }

    @Test fun customPidOnlySupportsMode21And22AndVerifiedEcho() = runTest {
        val spec = CustomPidSpec(name = "Transmission temp", mode = 22, pidHex = "F190", formula = "A-40")
        assertNull(CustomPidEngine.validate(spec))
        assertEquals("22F190", CustomPidEngine.buildRequest(spec))
        assertNotNull(CustomPidEngine.validate(spec.copy(mode = 1)))
        assertNotNull(CustomPidEngine.validate(spec.copy(pidHex = "F19")))
        assertNotNull(CustomPidEngine.validate(spec.copy(header = "7E0")))

        val transport = FakeObdTransport { cmd ->
            when (cmd) {
                "22F190" -> FakeObdTransport.FakeResponse("62 F1 90 5A")
                "22F191" -> FakeObdTransport.FakeResponse("62 F1 91 7F")
                "21F200" -> FakeObdTransport.FakeResponse("61 F2 00 10")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        }
        transport.open()
        val client = Elm327Client(transport)
        val ok = CustomPidEngine.read(client, spec)
        assertTrue(ok.verifiedReply)
        assertEquals(50.0, ok.value!!, 0.0001)
        assertEquals("50", ok.display)

        val wrongEcho = CustomPidEngine.read(client, spec.copy(pidHex = "F191"))
        assertEquals(87.0, wrongEcho.value!!, 0.0001)
        val noEcho = CustomPidEngine.read(client, spec.copy(pidHex = "F192"))
        assertNull(noEcho.value)
        assertFalse(noEcho.verifiedReply)

        val mode21 = CustomPidEngine.read(client, spec.copy(mode = 21, pidHex = "F200", formula = "A"))
        assertEquals(16.0, mode21.value!!, 0.0001)
    }

    @Test fun dtcCatalogProvidesPlainLanguageAndUrgencyWithoutGuessingUnknownCodes() {
        val critical = DtcCatalog.describe("P0217")
        assertEquals(DtcUrgency.IMMEDIATE, critical.urgency)
        assertTrue(critical.plainLanguage.contains("Safety first"))
        val emissions = DtcCatalog.describe("P0420")
        assertEquals(DtcUrgency.MONITOR, emissions.urgency)
        val unknown = DtcCatalog.describe("P1A2B")
        assertFalse(unknown.known)
        assertEquals(DtcUrgency.UNKNOWN, unknown.urgency)
        assertTrue(unknown.plainLanguage.contains("not guessed", ignoreCase = true))
    }

    @Test fun adapterHealthReportBuildsChecklistAndSanitizedLogWithoutPersonalData() {
        val info = AdapterInfo(
            identity = "ELM327 v1.5",
            protocolCode = "6",
            protocolDescription = "ISO 15765-4 CAN (11-bit ID, 500 kbit/s)",
            supportedInitCommands = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0", "ATI", "0100", "ATDPN"),
            unsupportedInitCommands = listOf("STI"),
            ecuVerified = true,
            initialPidBitmapResponse = "41 00 BE 3F A8 13",
            fastResponseSuffix = true,
        )
        val sensors = listOf(
            SensorRecord(pid = 0x0C, name = PidCatalog.name(0x0C), unit = "rpm", status = Reliability.WORKING, advertised = true, priority = SensorPriority.FAST),
            SensorRecord(pid = 0x05, name = PidCatalog.name(0x05), unit = "°C", status = Reliability.WORKING, advertised = true, priority = SensorPriority.SLOW),
            SensorRecord(pid = 0x2F, name = PidCatalog.name(0x2F), unit = "%", status = Reliability.UNSUPPORTED, advertised = false, priority = SensorPriority.SLOW),
        )
        val measurements = mapOf(
            0x0C to Measurement(0x0C, PidCatalog.name(0x0C), 900.0, "rpm", "test", 1_000, Reliability.WORKING, raw = "41 0C 0E 10", priority = SensorPriority.FAST),
        )
        val benchmark = AdapterBenchmarkResult(
            durationMs = 1000, attempted = 5, successful = 5, failed = 0, timeouts = 0,
            averageLatencyMs = 120, maxLatencyMs = 180, commandsPerSecond = 5.0,
            statusCounts = mapOf("OK" to 5), completed = true, notes = listOf("stable"),
        )
        val report = AdapterHealth.build(info, info.vehicleProtocol, sensors, benchmark, measurements, clockMs = 1_700_000_000_000L)
        assertEquals("ELM327 v1.5", report.firmware)
        assertTrue(report.protocol.contains("ISO 15765-4"))
        assertEquals("6", report.protocolCode)
        assertTrue(report.ecuVerified)
        assertTrue(report.fastResponseSuffix)
        assertEquals(120L, report.averageLatencyMs)
        assertEquals(2, report.supportedCount)
        assertEquals(3, report.totalCount)
        assertEquals(listOf(0x05, 0x0C, 0x2F), report.checklist.map { it.pid })
        val rpm = report.checklist.first { it.pid == 0x0C }
        assertTrue(rpm.supported && rpm.working)
        assertEquals("900 rpm", rpm.latestValue)
        assertFalse(report.checklist.first { it.pid == 0x2F }.supported)
        assertTrue(report.logText.contains("PID checklist (2/3 supported)"))
        assertTrue(report.logText.contains("avg 120 ms"))
        assertTrue(report.logText.contains("Fast-response suffix: enabled"))
        assertTrue(report.logText.contains("STI"))

        // Sanitizer strips identifiers that could leak from diagnostics or adapter text.
        val dirty = "Contact user@example.com at 192.168.1.20:5555 /data/user/0/secret VIN MA3EYD32S00123456 MAC 00:1A:7D:DA:71:4A https://example.com/?token=abc +91 98765 43210"
        val clean = DiagnosticLogSanitizer.sanitize(dirty)
        assertFalse(clean.contains("user@example.com"))
        assertFalse(clean.contains("MA3EYD32S00123456"))
        assertFalse(clean.contains("00:1A:7D:DA:71:4A"))
        assertFalse(clean.contains("token=abc"))
        assertFalse(clean.contains("/data/user"))
        assertFalse(clean.contains("98765"))
        assertTrue(clean.contains("[email]"))
        assertTrue(clean.contains("[device-id]"))
        assertTrue(clean.contains("[redacted-id]"))
    }

    @Test fun adapterHealthReportOfflineNeverInventsFirmwareProtocolOrLatency() {
        val report = AdapterHealth.build(null, null, SensorInventory.initialNotTested(), benchmark = null, clockMs = null)
        assertTrue(report.firmware.contains("Not connected"))
        assertTrue(report.protocol.contains("Not detected"))
        assertNull(report.protocolCode)
        assertNull(report.averageLatencyMs)
        assertFalse(report.ecuVerified)
        assertFalse(report.fastResponseSuffix)
        assertEquals(0, report.supportedCount)
        assertTrue(report.checklist.none { it.supported })
        assertTrue(report.logText.contains("Benchmark: not run"))
    }
}

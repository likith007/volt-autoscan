package com.volt.autoscan.data.report

import com.volt.autoscan.data.DtcScanWithRecords
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity

/** Renders a [ReportData] snapshot into paginated plain-text PDF pages through [PdfWriter]. */
object ReportPdf {
    private const val LINES_PER_PAGE = 68

    fun export(data: ReportData): ByteArray {
        val lines = buildLines(data)
        val chunked = lines.chunked(LINES_PER_PAGE)
        return PdfWriter.build("VOLT AutoScan Vehicle Report", chunked.map { PdfWriter.Page(it) })
    }

    fun buildLines(data: ReportData): List<String> {
        val lines = ArrayList<String>()
        lines += "Generated: ${ReportFormat.timestamp(data.generatedAtMs, withSeconds = true)}   App: ${data.appVersion}"
        lines += "Vehicle: ${data.vehicleLabel}"
        lines += ""
        lines += "SUMMARY"
        lines += "  Trips recorded: ${data.totalTrips}    Distance (all trips): ${ReportFormat.num(data.totalDistanceKm)} km"
        lines += "  Driving time (all trips): ${ReportFormat.minutes(data.totalDrivingSec)} min    Idle: ${ReportFormat.minutes(data.totalIdleSec)} min"
        lines += "  Fuel used by trips: ${ReportFormat.num(data.totalFuelUsedL)} L    Estimated trip fuel cost: ${ReportFormat.num(data.totalTripCost)}"
        lines += "  Totals distance: ${ReportFormat.num(data.totalsDistanceKm)} km    Totals fuel: ${ReportFormat.num(data.totalsFuelUsedL)} L    Totals cost: ${ReportFormat.num(data.totalsFuelCost)}"
        lines += "  Refuels logged: ${data.refuels.size} (${ReportFormat.num(data.refuelTotalLitres)} L, ${ReportFormat.num(data.refuelTotalCost)}) — logged refuels are separate from fuel consumed by trips"
        lines += "  DTC scans: ${data.scans.size}    DTC records: ${data.totalDtcRecords}"
        data.latestHealth?.let { h ->
            lines += "  Latest health score: ${h.overall}/100 (${h.confidence}, confidence ${h.confidencePercent}%)"
            lines += "  Health summary: ${h.summary}"
        }
        lines += "  Maintenance items: ${data.maintenance.size}"
        lines += ""

        lines += "TRIPS (${data.trips.size})"
        if (data.trips.isEmpty()) lines += "  (no trips recorded)"
        lines += "  Started -> Ended (UTC)          Dur  Dist km  Fuel L   km/L   Max   Int  Provenance    Method         Conf"
        for (t in data.trips) {
            lines += tripLine(t)
        }
        lines += ""

        lines += "REFUELS (${data.refuels.size})"
        if (data.refuels.isEmpty()) lines += "  (no refuels recorded)"
        for (r in data.refuels) lines += refuelLine(r)
        lines += ""

        lines += "DIAGNOSTIC TROUBLE CODES (${data.totalDtcRecords} records in ${data.scans.size} scans)"
        if (data.scans.isEmpty()) lines += "  (no DTC scans recorded)"
        for (scan in data.scans) {
            lines += scanLines(scan)
        }
        lines += ""

        lines += "HEALTH SNAPSHOTS (${data.health.size})"
        if (data.health.isEmpty()) lines += "  (no health snapshots recorded)"
        for (h in data.health) lines += healthLines(h)
        lines += ""

        lines += "MAINTENANCE (${data.maintenance.size})"
        if (data.maintenance.isEmpty()) lines += "  (no maintenance items)"
        for (m in data.maintenance) lines += maintenanceLines(m)
        return lines
    }

    private fun tripLine(t: TripEntity): String {
        val period = "${ReportFormat.timestamp(t.startedAtMs).substring(5)} -> ${ReportFormat.timestamp(t.endedAtMs).substring(11)}"
        val dur = ReportFormat.num(t.durationSec / 60.0, 0)
        val dist = ReportFormat.num(t.distanceKm, 2)
        val fuel = ReportFormat.num(t.fuelUsedL, 2)
        val eco = ReportFormat.num(t.avgKmPerL, 1).padStart(5)
        val top = ReportFormat.num(t.maxSpeedKph, 0).padStart(3)
        val ints = t.connectionInterruptions.toString().padStart(2)
        val totalsFlag = if (t.includedInTotals) "" else " [excluded from totals]"
        val statusFlag = if (t.tripStatus == "INTERRUPTED") " [INTERRUPTED]" else ""
        val flag = "$statusFlag$totalsFlag"
        return "  $period  ${dur.padStart(3)}m ${dist.padStart(6)} ${fuel.padStart(6)} $eco  $top  $ints  " +
            "${t.fuelProvenance.take(11).padEnd(13)} ${t.fuelMethod.take(12).padEnd(14)} ${t.confidence}$flag"
    }

    private fun refuelLine(r: RefuelEntity): String {
        val odo = r.odometerKm?.let { "  odo ${ReportFormat.num(it, 1)} km" } ?: ""
        val station = r.station?.takeIf { it.isNotBlank() }?.let { "  @ $it" } ?: ""
        val notes = r.notes?.takeIf { it.isNotBlank() }?.let { "  note: $it" } ?: ""
        return "  ${ReportFormat.timestamp(r.timestampMs)}  ${ReportFormat.num(r.litres, 2)} L x ${ReportFormat.num(r.pricePerLitre, 2)} = ${ReportFormat.num(r.totalCost, 2)}" +
            (if (r.fullTank) "  [full tank]" else "  [partial]") + odo + station + notes
    }

    private fun scanLines(scan: DtcScanWithRecords): List<String> {
        val out = ArrayList<String>()
        val s = scan.scan
        val kind = if (s.clearEvent) "CLEAR EVENT (Mode 04)" else "SCAN"
        out += "  ${ReportFormat.timestamp(s.timestampMs, withSeconds = true)}  $kind  stored=${s.storedCount} pending=${s.pendingCount} permanent=${s.permanentCount}" +
            if (s.freezeFrameAvailable) "  freeze-frame available" else ""
        if (s.warnings.isNotBlank()) out += "    Adapter warnings: ${s.warnings}"
        if (scan.records.isEmpty()) out += "    No codes returned."
        for (r in scan.records) {
            val known = if (r.known) "" else " (unknown code — raw value preserved)"
            out += "    ${r.code} [${r.status}/${r.severity}] ${r.description}$known"
            if (r.likelyCauses.isNotBlank()) out += "      Likely causes: ${r.likelyCauses}"
            if (r.nextChecks.isNotBlank()) out += "      Next checks: ${r.nextChecks}"
            r.freezeFrame?.takeIf { it.isNotBlank() }?.let { out += "      Freeze frame: $it" }
        }
        return out
    }

    private fun healthLines(h: HealthSnapshotEntity): List<String> {
        val out = ArrayList<String>()
        out += "  ${ReportFormat.timestamp(h.timestampMs, withSeconds = true)}  Score ${h.overall}/100  Confidence ${h.confidence} (${h.confidencePercent}%)  Critical findings: ${h.criticalCount}"
        if (h.summary.isNotBlank()) out += "    ${h.summary}"
        if (h.criticalJson.isNotBlank() && h.criticalJson != "[]") out += "    Critical: ${h.criticalJson.removeSurrounding("[\"", "\"]").replace("\",\"", "; ").take(400)}"
        return out
    }

    private fun maintenanceLines(m: MaintenanceItemEntity): List<String> {
        val due = buildString {
            m.dueAtMs?.let { append(" due ${ReportFormat.timestamp(it)}") }
            m.dueOdometerKm?.let { append(" at ${ReportFormat.num(it, 0)} km") }
        }
        val done = if (m.completed) " [completed${m.completedAtMs?.let { " ${ReportFormat.timestamp(it)}" } ?: ""}]" else ""
        val detail = if (m.detail.isNotBlank()) " — ${m.detail}" else ""
        return listOf("  ${m.title}$detail$due$done")
    }
}

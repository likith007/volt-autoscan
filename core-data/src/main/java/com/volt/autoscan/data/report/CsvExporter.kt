package com.volt.autoscan.data.report

import com.volt.autoscan.data.DtcScanWithRecords
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity

/**
 * RFC 4180 CSV report with a summary and one section per data type. Pure Kotlin so it can be
 * unit-tested on the JVM and reused for file export through the app's FileProvider.
 */
object CsvExporter {
    fun export(data: ReportData): String {
        val sb = StringBuilder()
        fun row(vararg cells: Any?) {
            sb.append(cells.joinToString(",") { escape(it?.toString() ?: "") }).append("\r\n")
        }
        fun section(title: String) {
            sb.append("\r\n")
            row("[$title]")
        }

        row("VOLT AutoScan Report")
        row("Generated", ReportFormat.timestamp(data.generatedAtMs, withSeconds = true))
        row("Vehicle", data.vehicleLabel)
        row("App version", data.appVersion)
        row("Disclaimer", "Informational only - not a certified mechanical inspection. Generated locally on device.")

        section("SUMMARY")
        row("Metric", "Value")
        row("Trips recorded (history)", data.totalTrips)
        row("Distance, all trips (km)", ReportFormat.num(data.totalDistanceKm))
        row("Driving time, all trips (min)", ReportFormat.num(data.totalDrivingSec / 60.0, 1))
        row("Idle time, all trips (min)", ReportFormat.num(data.totalIdleSec / 60.0, 1))
        row("Fuel used by trips (L)", ReportFormat.num(data.totalFuelUsedL))
        row("Estimated trip fuel cost", ReportFormat.num(data.totalTripCost))
        row("Totals distance (km)", ReportFormat.num(data.totalsDistanceKm))
        row("Totals fuel used (L)", ReportFormat.num(data.totalsFuelUsedL))
        row("Refuels logged", data.refuels.size)
        row("Refuel volume (L, separate from consumed fuel)", ReportFormat.num(data.refuelTotalLitres))
        row("Refuel cost", ReportFormat.num(data.refuelTotalCost))
        row("DTC scans", data.scans.size)
        row("DTC records", data.totalDtcRecords)
        row("Latest health score", data.latestHealth?.let { "${it.overall}/100 (${it.confidence}, ${it.confidencePercent}%)" } ?: "--")
        row("Maintenance items", data.maintenance.size)

        section("TRIPS")
        row(
            "Started (UTC)", "Ended (UTC)", "Duration (min)", "Driving (min)", "Idle (min)", "Unclassified (min)",
            "Distance (km)", "Avg speed (km/h)", "Max speed (km/h)", "Fuel used (L)", "Idle fuel (L)",
            "Avg km/L", "Estimated cost", "Interruptions", "Fuel provenance", "Fuel method", "Confidence",
            "Fuel valid fraction", "Included in totals", "Data quality note",
        )
        for (t in data.trips) {
            row(
                ReportFormat.timestamp(t.startedAtMs, withSeconds = true), ReportFormat.timestamp(t.endedAtMs, withSeconds = true),
                ReportFormat.num(t.durationSec / 60.0, 2), ReportFormat.num(t.drivingSec / 60.0, 2), ReportFormat.num(t.idleSec / 60.0, 2),
                ReportFormat.num(t.unclassifiedSec / 60.0, 2), ReportFormat.num(t.distanceKm, 3),
                ReportFormat.num(t.avgSpeedKph, 1), ReportFormat.num(t.maxSpeedKph, 1),
                ReportFormat.num(t.fuelUsedL, 4), ReportFormat.num(t.idleFuelL, 4),
                ReportFormat.num(t.avgKmPerL, 2), ReportFormat.num(t.estimatedCost, 2), t.connectionInterruptions,
                t.fuelProvenance, t.fuelMethod, t.confidence, ReportFormat.num(t.fuelValidFraction, 3),
                if (t.includedInTotals) "yes" else "no (totals reset)", t.dataQualityNote,
            )
        }
        if (data.trips.isEmpty()) row("(no trips recorded)")

        section("REFUELS")
        row("Timestamp (UTC)", "Litres", "Price per litre", "Total cost", "Odometer (km)", "Full tank", "Station", "Notes")
        for (r in data.refuels) row(*refuelCells(r))
        if (data.refuels.isEmpty()) row("(no refuels recorded)")

        section("DTC_RECORDS")
        row("Scanned (UTC)", "Service", "Code", "Status", "Severity", "Category", "Known", "Description", "Likely causes", "Next checks", "Freeze frame")
        for (scan in data.scans) {
            if (scan.records.isEmpty()) {
                row(
                    ReportFormat.timestamp(scan.scan.timestampMs, withSeconds = true),
                    if (scan.scan.clearEvent) "Mode 04 clear event" else "Mode 03/07/0A scan",
                    "", "", "", "", "", if (scan.scan.warnings.isNotBlank()) "No codes returned; ${scan.scan.warnings}" else "No codes returned",
                    "", "", "",
                )
            }
            for (rec in scan.records) {
                row(
                    ReportFormat.timestamp(scan.scan.timestampMs, withSeconds = true),
                    if (scan.scan.clearEvent) "Mode 04 clear event" else "Mode 03/07/0A scan",
                    rec.code, rec.status, rec.severity, rec.category, if (rec.known) "yes" else "no",
                    rec.description, rec.likelyCauses, rec.nextChecks, rec.freezeFrame ?: "",
                )
            }
        }
        if (data.scans.isEmpty()) row("(no DTC scans recorded)")

        section("HEALTH_SNAPSHOTS")
        row("Timestamp (UTC)", "Overall score", "Confidence", "Confidence %", "Critical findings", "Summary")
        for (h in data.health) {
            row(ReportFormat.timestamp(h.timestampMs, withSeconds = true), h.overall, h.confidence, h.confidencePercent, h.criticalCount, h.summary)
        }
        if (data.health.isEmpty()) row("(no health snapshots recorded)")

        section("MAINTENANCE")
        row("Title", "Detail", "Due at (UTC)", "Due odometer (km)", "Completed", "Completed at (UTC)", "Created at (UTC)")
        for (m in data.maintenance) row(*maintenanceCells(m))
        if (data.maintenance.isEmpty()) row("(no maintenance items)")

        return sb.toString()
    }

    private fun refuelCells(r: RefuelEntity): Array<Any?> = arrayOf(
        ReportFormat.timestamp(r.timestampMs, withSeconds = true), ReportFormat.num(r.litres, 2),
        ReportFormat.num(r.pricePerLitre, 2), ReportFormat.num(r.totalCost, 2),
        r.odometerKm?.let { ReportFormat.num(it, 1) } ?: "", if (r.fullTank) "yes" else "no",
        r.station ?: "", r.notes ?: "",
    )

    private fun maintenanceCells(m: MaintenanceItemEntity): Array<Any?> = arrayOf(
        m.title, m.detail, m.dueAtMs?.let { ReportFormat.timestamp(it, withSeconds = true) } ?: "",
        m.dueOdometerKm?.let { ReportFormat.num(it, 1) } ?: "", if (m.completed) "yes" else "no",
        m.completedAtMs?.let { ReportFormat.timestamp(it, withSeconds = true) } ?: "",
        ReportFormat.timestamp(m.createdAtMs, withSeconds = true),
    )

    /** RFC 4180 field escaping: quote fields containing comma, quote, CR or LF; double embedded quotes. */
    fun escape(field: String): String {
        val needsQuoting = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuoting) "\"" + field.replace("\"", "\"\"") + "\"" else field
    }
}

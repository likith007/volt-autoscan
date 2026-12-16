package com.volt.autoscan.data.backup

import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.data.DtcScanEntity
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Versioned, human-readable JSON backup codec. IDs are never trusted from a file; rows are re-keyed
 * on restore. Only schema version 1 exists today; newer versions are rejected with a clear message.
 */
object BackupCodec {
    const val FORMAT = "volt-autoscan-backup"
    const val SCHEMA_VERSION = 1

    fun encode(document: BackupDocument): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("schemaVersion", SCHEMA_VERSION)
        root.put("exportedAtMs", document.exportedAtMs)
        root.put("appVersion", document.appVersion)
        root.put("vehicleLabel", document.vehicleLabel)

        root.put("trips", JSONArray().apply {
            document.trips.forEach { put(tripToJson(it)) }
        })
        root.put("refuels", JSONArray().apply {
            document.refuels.forEach { put(refuelToJson(it)) }
        })
        root.put("dtcScans", JSONArray().apply {
            document.scans.forEach { scan ->
                put(JSONObject().apply {
                    put("scan", scanToJson(scan.scan))
                    put("records", JSONArray().apply { scan.records.forEach { put(recordToJson(it)) } })
                })
            }
        })
        root.put("healthSnapshots", JSONArray().apply {
            document.healthSnapshots.forEach { put(healthToJson(it)) }
        })
        root.put("maintenance", JSONArray().apply {
            document.maintenance.forEach { put(maintenanceToJson(it)) }
        })
        root.put("alertEvents", JSONArray().apply {
            document.alertEvents.forEach { put(alertToJson(it)) }
        })
        root.put("settings", JSONObject().apply {
            document.settings.toSortedMap().forEach { (k, v) -> put(k, v) }
        })
        return root.toString(2)
    }

    @Throws(BackupException::class)
    fun decode(json: String): BackupDocument {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw BackupException("The selected file is not valid JSON", e)
        }
        if (root.optString("format", "") != FORMAT) {
            throw BackupException("This file is not a VOLT AutoScan backup (missing format marker)")
        }
        val version = if (root.has("schemaVersion") && !root.isNull("schemaVersion")) root.optInt("schemaVersion", -1) else -1
        if (version <= 0) throw BackupException("Backup is missing a valid schemaVersion")
        if (version > SCHEMA_VERSION) {
            throw BackupException("Backup schema version $version is newer than this app supports (max $SCHEMA_VERSION). Update the app and try again.")
        }
        try {
            val exportedAt = root.optLong("exportedAtMs", 0L)
            val appVersion = root.optString("appVersion", "")
            val vehicleLabel = root.optString("vehicleLabel", "")
            val trips = root.optJSONArray("trips").objects().map { tripFromJson(it) }
            val refuels = root.optJSONArray("refuels").objects().map { refuelFromJson(it) }
            val scans = root.optJSONArray("dtcScans").objects().map { wrapper ->
                val scan = scanFromJson(wrapper.getJSONObject("scan"))
                val records = wrapper.optJSONArray("records").objects().map { recordFromJson(it) }
                BackupScan(scan, records)
            }
            val health = root.optJSONArray("healthSnapshots").objects().map { healthFromJson(it) }
            val maintenance = root.optJSONArray("maintenance").objects().map { maintenanceFromJson(it) }
            val alerts = root.optJSONArray("alertEvents").objects().map { alertFromJson(it) }
            val settings = LinkedHashMap<String, String>()
            root.optJSONObject("settings")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (!obj.isNull(key)) settings[key] = obj.getString(key)
                }
            }
            return BackupDocument(
                schemaVersion = version, exportedAtMs = exportedAt, appVersion = appVersion, vehicleLabel = vehicleLabel,
                trips = trips, refuels = refuels, scans = scans, healthSnapshots = health,
                maintenance = maintenance, alertEvents = alerts, settings = settings,
            )
        } catch (e: BackupException) {
            throw e
        } catch (e: JSONException) {
            throw BackupException("Backup file is incomplete or malformed: ${e.message ?: "invalid field"}", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException("Backup contains an invalid value: ${e.message ?: "invalid field"}", e)
        }
    }

    // ---- Encoding -------------------------------------------------------------------------
    private fun JSONObject.putNum(key: String, value: Double?) {
        put(key, if (value != null && value.isFinite()) value else JSONObject.NULL)
    }

    private fun JSONObject.putNullable(key: String, value: Any?) {
        put(key, value ?: JSONObject.NULL)
    }

    private fun tripToJson(t: TripEntity): JSONObject = JSONObject().apply {
        put("id", t.id)
        put("startedAtMs", t.startedAtMs); put("endedAtMs", t.endedAtMs)
        put("durationSec", t.durationSec); put("drivingSec", t.drivingSec); put("idleSec", t.idleSec)
        put("unclassifiedSec", t.unclassifiedSec); put("distanceKm", t.distanceKm)
        putNullable("avgSpeedKph", t.avgSpeedKph); put("maxSpeedKph", t.maxSpeedKph)
        put("fuelUsedL", t.fuelUsedL); put("idleFuelL", t.idleFuelL)
        putNullable("avgKmPerL", t.avgKmPerL); put("estimatedCost", t.estimatedCost)
        put("connectionInterruptions", t.connectionInterruptions)
        put("fuelProvenance", t.fuelProvenance); put("fuelMethod", t.fuelMethod); put("confidence", t.confidence)
        put("fuelValidFraction", t.fuelValidFraction); put("dataQualityNote", t.dataQualityNote)
        put("createdAtMs", t.createdAtMs); put("includedInTotals", t.includedInTotals)
    }

    private fun refuelToJson(r: RefuelEntity): JSONObject = JSONObject().apply {
        put("id", r.id); put("timestampMs", r.timestampMs); put("litres", r.litres)
        put("pricePerLitre", r.pricePerLitre); put("totalCost", r.totalCost)
        putNullable("odometerKm", r.odometerKm); putNullable("station", r.station); putNullable("notes", r.notes)
        put("fullTank", r.fullTank); put("createdAtMs", r.createdAtMs)
    }

    private fun scanToJson(s: DtcScanEntity): JSONObject = JSONObject().apply {
        put("id", s.id); put("timestampMs", s.timestampMs)
        put("storedCount", s.storedCount); put("pendingCount", s.pendingCount); put("permanentCount", s.permanentCount)
        put("freezeFrameAvailable", s.freezeFrameAvailable); put("warnings", s.warnings); put("clearEvent", s.clearEvent)
    }

    private fun recordToJson(r: DtcRecordEntity): JSONObject = JSONObject().apply {
        put("id", r.id); put("scanId", r.scanId); put("timestampMs", r.timestampMs); put("code", r.code)
        put("description", r.description); put("category", r.category); put("severity", r.severity)
        put("status", r.status); put("known", r.known); put("likelyCauses", r.likelyCauses)
        put("nextChecks", r.nextChecks); putNullable("freezeFrame", r.freezeFrame)
    }

    private fun healthToJson(h: HealthSnapshotEntity): JSONObject = JSONObject().apply {
        put("id", h.id); put("timestampMs", h.timestampMs); put("overall", h.overall); put("confidence", h.confidence)
        put("confidencePercent", h.confidencePercent); put("criticalCount", h.criticalCount)
        put("summary", h.summary); put("categoriesJson", h.categoriesJson); put("criticalJson", h.criticalJson)
    }

    private fun maintenanceToJson(m: MaintenanceItemEntity): JSONObject = JSONObject().apply {
        put("id", m.id); put("title", m.title); put("detail", m.detail)
        putNullable("dueAtMs", m.dueAtMs); putNullable("dueOdometerKm", m.dueOdometerKm)
        put("completed", m.completed); putNullable("completedAtMs", m.completedAtMs); put("createdAtMs", m.createdAtMs)
    }

    private fun alertToJson(a: AlertEventEntity): JSONObject = JSONObject().apply {
        put("id", a.id); put("timestampMs", a.timestampMs); put("key", a.key); put("title", a.title)
        put("message", a.message); put("severity", a.severity); put("acknowledged", a.acknowledged)
    }

    // ---- Decoding -------------------------------------------------------------------------
    private fun JSONArray?.objects(): List<JSONObject> {
        if (this == null) return emptyList()
        val out = ArrayList<JSONObject>(length())
        for (i in 0 until length()) {
            val item = optJSONObject(i) ?: throw BackupException("Backup array contains a non-object entry at index $i")
            out.add(item)
        }
        return out
    }

    private fun JSONObject.reqString(key: String): String {
        if (!has(key) || isNull(key)) throw BackupException("Backup field '$key' is missing")
        return getString(key)
    }

    private fun JSONObject.reqLong(key: String): Long {
        if (!has(key) || isNull(key)) throw BackupException("Backup field '$key' is missing")
        return getLong(key)
    }

    private fun JSONObject.reqInt(key: String): Int {
        if (!has(key) || isNull(key)) throw BackupException("Backup field '$key' is missing")
        return getInt(key)
    }

    private fun JSONObject.reqDouble(key: String): Double {
        if (!has(key) || isNull(key)) throw BackupException("Backup field '$key' is missing")
        val d = getDouble(key)
        if (!d.isFinite()) throw BackupException("Backup field '$key' must be a finite number")
        return d
    }

    private fun JSONObject.optFiniteDouble(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val d = getDouble(key)
        if (!d.isFinite()) throw BackupException("Backup field '$key' must be a finite number")
        return d
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else getString(key)

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else getLong(key)

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (!has(key) || isNull(key)) null else getInt(key)

    private fun JSONObject.optBool(key: String, default: Boolean): Boolean =
        if (!has(key) || isNull(key)) default else getBoolean(key)

    private fun tripFromJson(o: JSONObject): TripEntity = TripEntity(
        id = 0,
        startedAtMs = o.reqLong("startedAtMs"), endedAtMs = o.reqLong("endedAtMs"),
        durationSec = o.reqDouble("durationSec"), drivingSec = o.reqDouble("drivingSec"), idleSec = o.reqDouble("idleSec"),
        unclassifiedSec = o.reqDouble("unclassifiedSec"), distanceKm = o.reqDouble("distanceKm"),
        avgSpeedKph = o.optFiniteDouble("avgSpeedKph"), maxSpeedKph = o.reqDouble("maxSpeedKph"),
        fuelUsedL = o.reqDouble("fuelUsedL"), idleFuelL = o.reqDouble("idleFuelL"),
        avgKmPerL = o.optFiniteDouble("avgKmPerL"), estimatedCost = o.reqDouble("estimatedCost"),
        connectionInterruptions = o.reqInt("connectionInterruptions"),
        fuelProvenance = o.reqString("fuelProvenance"), fuelMethod = o.reqString("fuelMethod"),
        confidence = o.reqString("confidence"), fuelValidFraction = o.reqDouble("fuelValidFraction"),
        dataQualityNote = o.reqString("dataQualityNote"), createdAtMs = o.reqLong("createdAtMs"),
        includedInTotals = o.optBool("includedInTotals", true),
    ).also {
        if (it.startedAtMs < 0 || it.endedAtMs < it.startedAtMs) throw BackupException("Backup contains a trip with invalid timestamps")
        if (it.distanceKm < 0 || it.fuelUsedL < 0 || it.durationSec < 0) throw BackupException("Backup contains a trip with negative totals")
    }

    private fun refuelFromJson(o: JSONObject): RefuelEntity = RefuelEntity(
        id = 0, timestampMs = o.reqLong("timestampMs"), litres = o.reqDouble("litres"),
        pricePerLitre = o.reqDouble("pricePerLitre"), totalCost = o.reqDouble("totalCost"),
        odometerKm = o.optFiniteDouble("odometerKm"), station = o.optNullableString("station"),
        notes = o.optNullableString("notes"), fullTank = o.optBool("fullTank", true), createdAtMs = o.optNullableLong("createdAtMs") ?: o.reqLong("timestampMs"),
    ).also {
        if (it.litres <= 0.0 || it.litres > 500.0) throw BackupException("Backup contains a refuel with invalid litres")
        if (it.pricePerLitre < 0.0 || it.totalCost < 0.0) throw BackupException("Backup contains a refuel with negative price")
    }

    private fun scanFromJson(o: JSONObject): DtcScanEntity = DtcScanEntity(
        id = 0, timestampMs = o.reqLong("timestampMs"), storedCount = o.reqInt("storedCount"),
        pendingCount = o.reqInt("pendingCount"), permanentCount = o.reqInt("permanentCount"),
        freezeFrameAvailable = o.optBool("freezeFrameAvailable", false), warnings = o.optString("warnings", ""),
        clearEvent = o.optBool("clearEvent", false),
    )

    private fun recordFromJson(o: JSONObject): DtcRecordEntity = DtcRecordEntity(
        id = 0, scanId = 0, timestampMs = o.reqLong("timestampMs"), code = o.reqString("code"),
        description = o.reqString("description"), category = o.reqString("category"), severity = o.reqString("severity"),
        status = o.reqString("status"), known = o.optBool("known", false), likelyCauses = o.optString("likelyCauses", ""),
        nextChecks = o.optString("nextChecks", ""), freezeFrame = o.optNullableString("freezeFrame"),
    )

    private fun healthFromJson(o: JSONObject): HealthSnapshotEntity = HealthSnapshotEntity(
        id = 0, timestampMs = o.reqLong("timestampMs"), overall = o.reqInt("overall"), confidence = o.reqString("confidence"),
        confidencePercent = o.reqInt("confidencePercent"), criticalCount = o.reqInt("criticalCount"),
        summary = o.optString("summary", ""), categoriesJson = o.optString("categoriesJson", "[]"),
        criticalJson = o.optString("criticalJson", "[]"),
    )

    private fun maintenanceFromJson(o: JSONObject): MaintenanceItemEntity = MaintenanceItemEntity(
        id = 0, title = o.reqString("title"), detail = o.optString("detail", ""),
        dueAtMs = o.optNullableLong("dueAtMs"), dueOdometerKm = o.optFiniteDouble("dueOdometerKm"),
        completed = o.optBool("completed", false), completedAtMs = o.optNullableLong("completedAtMs"),
        createdAtMs = o.optNullableLong("createdAtMs") ?: 0L,
    )

    private fun alertFromJson(o: JSONObject): AlertEventEntity = AlertEventEntity(
        id = 0, timestampMs = o.reqLong("timestampMs"), key = o.reqString("key"), title = o.reqString("title"),
        message = o.reqString("message"), severity = o.reqString("severity"), acknowledged = o.optBool("acknowledged", false),
    )
}

package com.volt.autoscan.data.backup

import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.CustomPidEntity
import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.data.DtcScanEntity
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity
import com.volt.autoscan.data.VehicleEntity
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Versioned, human-readable JSON backup codec. IDs are never trusted from a file; rows are re-keyed
 * on restore. Schema v1 backups remain readable (they merge into the active vehicle). Schema v2 adds
 * vehicle profiles and vehicleId references so every vehicle's data round-trips in isolation.
 * The v3 catalogue identity fields and custom PID list are additive optional extensions inside the
 * same v2 envelope, so old backups still decode and old readers ignore fields they do not know.
 */
object BackupCodec {
    const val FORMAT = "volt-autoscan-backup"
    const val SCHEMA_VERSION = 2

    private val KnownFuelKinds = setOf("PETROL", "DIESEL", "CNG", "LPG", "HYBRID", "ELECTRIC", "OTHER")
    private val KnownProvenance = setOf("VERIFIED", "THIRD_PARTY", "ESTIMATED", "USER_ENTERED")
    private val KnownDisplacementSources = KnownProvenance + "CATALOGUE"

    fun encode(document: BackupDocument): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("schemaVersion", SCHEMA_VERSION)
        root.put("exportedAtMs", document.exportedAtMs)
        root.put("appVersion", document.appVersion)
        root.put("vehicleLabel", document.vehicleLabel)

        root.put("vehicles", JSONArray().apply {
            document.vehicles.forEach { put(vehicleToJson(it)) }
        })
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
        if (document.customPids.isNotEmpty()) {
            root.put("customPids", JSONArray().apply {
                document.customPids.forEach { put(customPidToJson(it)) }
            })
        }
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
            val vehicles = if (version >= 2) root.optJSONArray("vehicles").objects().map { vehicleFromJson(it) } else emptyList()
            if (vehicles.isNotEmpty()) {
                val ids = HashSet<Long>()
                for (v in vehicles) {
                    if (!ids.add(v.id)) throw BackupException("Backup contains duplicate vehicle id ${v.id}")
                }
            }
            val defaultVehicleId = when {
                version == 1 -> 1L
                vehicles.isNotEmpty() -> vehicles.first().id
                else -> 1L
            }
            val trips = root.optJSONArray("trips").objects().map { tripFromJson(it, version, defaultVehicleId) }
            val refuels = root.optJSONArray("refuels").objects().map { refuelFromJson(it, version, defaultVehicleId) }
            val scans = root.optJSONArray("dtcScans").objects().map { wrapper ->
                val scan = scanFromJson(wrapper.getJSONObject("scan"), version, defaultVehicleId)
                val records = wrapper.optJSONArray("records").objects().map { recordFromJson(it) }
                BackupScan(scan, records)
            }
            val health = root.optJSONArray("healthSnapshots").objects().map { healthFromJson(it, version, defaultVehicleId) }
            val maintenance = root.optJSONArray("maintenance").objects().map { maintenanceFromJson(it, version, defaultVehicleId) }
            val alerts = root.optJSONArray("alertEvents").objects().map { alertFromJson(it, version, defaultVehicleId) }
            // Optional v3 extension. Absent in every v1/v2 backup — never invent entries.
            val customPids = root.optJSONArray("customPids").objects().map { customPidFromJson(it, version, defaultVehicleId) }
            val settings = LinkedHashMap<String, String>()
            root.optJSONObject("settings")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (!obj.isNull(key)) settings[key] = obj.getString(key)
                }
            }
            val document = BackupDocument(
                schemaVersion = version, exportedAtMs = exportedAt, appVersion = appVersion, vehicleLabel = vehicleLabel,
                trips = trips, refuels = refuels, scans = scans, healthSnapshots = health,
                maintenance = maintenance, alertEvents = alerts, settings = settings, vehicles = vehicles,
                customPids = customPids,
            )
            validateVehicleReferences(document)
            return document
        } catch (e: BackupException) {
            throw e
        } catch (e: JSONException) {
            throw BackupException("Backup file is incomplete or malformed: ${e.message ?: "invalid field"}", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException("Backup contains an invalid value: ${e.message ?: "invalid field"}", e)
        }
    }

    private fun validateVehicleReferences(document: BackupDocument) {
        if (document.vehicles.isEmpty()) {
            // Legacy v1 files (or empty documents) use the implicit single-vehicle id 1.
            val ids = document.scopedVehicleIds()
            if (ids.any { it != 1L }) {
                throw BackupException("Backup references an unknown vehicle id ${ids.first { it != 1L }}")
            }
            return
        }
        val valid = document.vehicles.mapTo(HashSet()) { it.id }
        val bad = document.scopedVehicleIds().firstOrNull { it !in valid }
        if (bad != null) throw BackupException("Backup row references vehicle id $bad that is not listed in the vehicles array")
    }

    private fun BackupDocument.scopedVehicleIds(): List<Long> = buildList {
        addAll(trips.map { it.vehicleId })
        addAll(refuels.map { it.vehicleId })
        addAll(scans.map { it.scan.vehicleId })
        addAll(healthSnapshots.map { it.vehicleId })
        addAll(maintenance.map { it.vehicleId })
        addAll(alertEvents.map { it.vehicleId })
        addAll(customPids.map { it.vehicleId })
    }

    // ---- Encoding -------------------------------------------------------------------------
    private fun JSONObject.putNum(key: String, value: Double?) {
        put(key, if (value != null && value.isFinite()) value else JSONObject.NULL)
    }

    private fun JSONObject.putNullable(key: String, value: Any?) {
        put(key, value ?: JSONObject.NULL)
    }

    private fun vehicleToJson(v: VehicleEntity): JSONObject = JSONObject().apply {
        put("id", v.id); put("name", v.name); put("profileId", v.profileId)
        put("displacementCc", v.displacementCc); put("cylinders", v.cylinders); put("fuelBlend", v.fuelBlend)
        put("volumetricEfficiency", v.volumetricEfficiency); put("calibrationFactor", v.calibrationFactor)
        put("fuelPricePerLitre", v.fuelPricePerLitre); put("currencySymbol", v.currencySymbol)
        put("gaugeMaxLph", v.gaugeMaxLph); put("coolantWarnC", v.coolantWarnC)
        put("coolantCriticalC", v.coolantCriticalC); put("voltageLowV", v.voltageLowV)
        put("voltageHighV", v.voltageHighV); put("rpmHigh", v.rpmHigh)
        put("createdAtMs", v.createdAtMs); put("updatedAtMs", v.updatedAtMs)
        // Additive v3 identity extension. Old v2 readers ignore these keys.
        put("fuelKind", v.fuelKind); put("brand", v.brand); put("model", v.model)
        put("modelYear", v.modelYear); put("catalogueVehicleId", v.catalogueVehicleId)
        put("catalogueSource", v.catalogueSource); put("catalogueProvenance", v.catalogueProvenance)
        put("isCustom", v.isCustom); put("displacementSource", v.displacementSource)
        put("catalogueDisplacementCc", v.catalogueDisplacementCc)
        // Additive v6 optional verified limits and local garage photo.
        putNullable("verifiedRedlineRpm", v.verifiedRedlineRpm)
        putNullable("verifiedCoolantWarnC", v.verifiedCoolantWarnC)
        putNullable("verifiedCoolantCriticalC", v.verifiedCoolantCriticalC)
        putNullable("localPhotoUri", v.localPhotoUri)
    }

    private fun tripToJson(t: TripEntity): JSONObject = JSONObject().apply {
        put("id", t.id); put("vehicleId", t.vehicleId)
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
        // Additive recovery status. Old v2 readers ignore this key; missing values restore as COMPLETED.
        put("tripStatus", t.tripStatus)
    }

    private fun refuelToJson(r: RefuelEntity): JSONObject = JSONObject().apply {
        put("id", r.id); put("vehicleId", r.vehicleId); put("timestampMs", r.timestampMs); put("litres", r.litres)
        put("pricePerLitre", r.pricePerLitre); put("totalCost", r.totalCost)
        putNullable("odometerKm", r.odometerKm); putNullable("station", r.station); putNullable("notes", r.notes)
        put("fullTank", r.fullTank); put("createdAtMs", r.createdAtMs)
    }

    private fun scanToJson(s: DtcScanEntity): JSONObject = JSONObject().apply {
        put("id", s.id); put("vehicleId", s.vehicleId); put("timestampMs", s.timestampMs)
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
        put("id", h.id); put("vehicleId", h.vehicleId); put("timestampMs", h.timestampMs); put("overall", h.overall)
        put("confidence", h.confidence); put("confidencePercent", h.confidencePercent); put("criticalCount", h.criticalCount)
        put("summary", h.summary); put("categoriesJson", h.categoriesJson); put("criticalJson", h.criticalJson)
    }

    private fun maintenanceToJson(m: MaintenanceItemEntity): JSONObject = JSONObject().apply {
        put("id", m.id); put("vehicleId", m.vehicleId); put("title", m.title); put("detail", m.detail)
        putNullable("dueAtMs", m.dueAtMs); putNullable("dueOdometerKm", m.dueOdometerKm)
        put("completed", m.completed); putNullable("completedAtMs", m.completedAtMs); put("createdAtMs", m.createdAtMs)
    }

    private fun alertToJson(a: AlertEventEntity): JSONObject = JSONObject().apply {
        put("id", a.id); put("vehicleId", a.vehicleId); put("timestampMs", a.timestampMs); put("key", a.key)
        put("title", a.title); put("message", a.message); put("severity", a.severity); put("acknowledged", a.acknowledged)
    }

    private fun customPidToJson(p: CustomPidEntity): JSONObject = JSONObject().apply {
        put("id", p.id); put("vehicleId", p.vehicleId); put("name", p.name)
        put("mode", p.mode); put("pid", p.pid); put("header", p.header)
        put("formula", p.formula); put("unit", p.unit)
        putNullable("minValue", p.minValue); putNullable("maxValue", p.maxValue)
        put("enabled", p.enabled); put("provenance", p.provenance); put("notes", p.notes)
        put("createdAtMs", p.createdAtMs); put("updatedAtMs", p.updatedAtMs)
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

    private fun JSONObject.optBool(key: String, default: Boolean): Boolean =
        if (!has(key) || isNull(key)) default else getBoolean(key)

    private fun JSONObject.reqVehicleId(version: Int, fallback: Long): Long {
        if (has("vehicleId") && !isNull("vehicleId")) {
            val id = getLong("vehicleId")
            if (id <= 0L) throw BackupException("Backup contains an invalid vehicleId $id")
            return id
        }
        if (version >= 2) return fallback
        return 1L
    }

    private fun vehicleFromJson(o: JSONObject): VehicleEntity {
        val id = o.reqLong("id")
        if (id <= 0L) throw BackupException("Backup contains a vehicle with invalid id $id")
        val name = o.reqString("name").trim()
        if (name.isEmpty()) throw BackupException("Backup contains a vehicle with an empty name")
        val blend = o.optString("fuelBlend", "E10")
        if (blend !in setOf("E0", "E10", "E20")) throw BackupException("Backup contains an unsupported fuel blend '$blend'")
        val v = VehicleEntity(
            id = id,
            name = name.take(80),
            profileId = o.optString("profileId", "hyundai-i20-pb-2011-1.2-kappa-mpi").take(120),
            displacementCc = o.reqDouble("displacementCc"),
            cylinders = o.reqInt("cylinders"),
            fuelBlend = blend,
            volumetricEfficiency = o.reqDouble("volumetricEfficiency"),
            calibrationFactor = o.reqDouble("calibrationFactor"),
            fuelPricePerLitre = o.reqDouble("fuelPricePerLitre"),
            currencySymbol = o.optString("currencySymbol", "₹").take(4).ifBlank { "₹" },
            gaugeMaxLph = o.optFiniteDouble("gaugeMaxLph") ?: 30.0,
            coolantWarnC = o.optFiniteDouble("coolantWarnC") ?: 100.0,
            coolantCriticalC = o.optFiniteDouble("coolantCriticalC") ?: 115.0,
            voltageLowV = o.optFiniteDouble("voltageLowV") ?: 12.2,
            voltageHighV = o.optFiniteDouble("voltageHighV") ?: 15.2,
            rpmHigh = o.optFiniteDouble("rpmHigh") ?: 5500.0,
            createdAtMs = o.optLong("createdAtMs", 0L).coerceAtLeast(0L),
            updatedAtMs = o.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
            // Missing fields in legacy v2 backups land on honest, non-fabricated defaults.
            fuelKind = KnownFuelKinds.firstOrNull { it.equals(o.optString("fuelKind", "PETROL"), ignoreCase = true) } ?: "OTHER",
            brand = o.optString("brand", "").take(40),
            model = o.optString("model", "").take(40),
            modelYear = o.optInt("modelYear", 0).takeIf { it == 0 || it in 1900..2100 } ?: 0,
            catalogueVehicleId = o.optString("catalogueVehicleId", "").take(120),
            catalogueSource = o.optString("catalogueSource", "").take(120),
            catalogueProvenance = KnownProvenance.firstOrNull { it.equals(o.optString("catalogueProvenance", "USER_ENTERED"), ignoreCase = true) } ?: "USER_ENTERED",
            isCustom = o.optBool("isCustom", false),
            displacementSource = KnownDisplacementSources.firstOrNull { it.equals(o.optString("displacementSource", "CATALOGUE"), ignoreCase = true) } ?: "USER_ENTERED",
            catalogueDisplacementCc = o.optFiniteDouble("catalogueDisplacementCc")?.takeIf { it in 0.0..10_000.0 } ?: 0.0,
            verifiedRedlineRpm = if (o.has("verifiedRedlineRpm") && !o.isNull("verifiedRedlineRpm")) o.optInt("verifiedRedlineRpm", 0).takeIf { it in 1000..12000 } else null,
            verifiedCoolantWarnC = if (o.has("verifiedCoolantWarnC") && !o.isNull("verifiedCoolantWarnC")) o.optInt("verifiedCoolantWarnC", 0).takeIf { it in 60..130 } else null,
            verifiedCoolantCriticalC = if (o.has("verifiedCoolantCriticalC") && !o.isNull("verifiedCoolantCriticalC")) o.optInt("verifiedCoolantCriticalC", 0).takeIf { it in 70..150 } else null,
            localPhotoUri = o.optNullableString("localPhotoUri")?.take(500)?.ifBlank { null },
        )
        if (v.displacementCc !in 50.0..10_000.0) throw BackupException("Backup contains a vehicle with invalid displacement")
        if (v.cylinders !in 1..16) throw BackupException("Backup contains a vehicle with invalid cylinder count")
        if (v.volumetricEfficiency !in 0.40..1.20) throw BackupException("Backup contains a vehicle with invalid volumetric efficiency")
        if (v.calibrationFactor !in 0.50..1.50) throw BackupException("Backup contains a vehicle with invalid calibration factor")
        if (v.fuelPricePerLitre !in 0.0..1000.0) throw BackupException("Backup contains a vehicle with invalid fuel price")
        if (v.gaugeMaxLph !in 5.0..100.0) throw BackupException("Backup contains a vehicle with invalid gauge maximum")
        if (v.coolantWarnC !in 60.0..130.0 || v.coolantCriticalC !in 70.0..150.0 || v.coolantCriticalC <= v.coolantWarnC) {
            throw BackupException("Backup contains a vehicle with invalid coolant thresholds")
        }
        if (v.voltageLowV !in 5.0..20.0 || v.voltageHighV !in 5.0..20.0 || v.voltageHighV <= v.voltageLowV) {
            throw BackupException("Backup contains a vehicle with invalid voltage thresholds")
        }
        if (v.rpmHigh !in 1000.0..12_000.0) throw BackupException("Backup contains a vehicle with invalid RPM threshold")
        return v
    }

    private fun tripFromJson(o: JSONObject, version: Int, fallbackVehicleId: Long): TripEntity = TripEntity(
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
        vehicleId = o.reqVehicleId(version, fallbackVehicleId),
        tripStatus = o.optString("tripStatus", "COMPLETED").takeIf { it == "COMPLETED" || it == "INTERRUPTED" } ?: "COMPLETED",
    ).also {
        if (it.startedAtMs < 0 || it.endedAtMs < it.startedAtMs) throw BackupException("Backup contains a trip with invalid timestamps")
        if (it.distanceKm < 0 || it.fuelUsedL < 0 || it.durationSec < 0) throw BackupException("Backup contains a trip with negative totals")
    }

    private fun refuelFromJson(o: JSONObject, version: Int, fallbackVehicleId: Long): RefuelEntity = RefuelEntity(
        id = 0, timestampMs = o.reqLong("timestampMs"), litres = o.reqDouble("litres"),
        pricePerLitre = o.reqDouble("pricePerLitre"), totalCost = o.reqDouble("totalCost"),
        odometerKm = o.optFiniteDouble("odometerKm"), station = o.optNullableString("station"),
        notes = o.optNullableString("notes"), fullTank = o.optBool("fullTank", true),
        createdAtMs = o.optNullableLong("createdAtMs") ?: o.reqLong("timestampMs"),
        vehicleId = o.reqVehicleId(version, fallbackVehicleId),
    ).also {
        if (it.litres <= 0.0 || it.litres > 500.0) throw BackupException("Backup contains a refuel with invalid litres")
        if (it.pricePerLitre < 0.0 || it.totalCost < 0.0) throw BackupException("Backup contains a refuel with negative price")
    }

    private fun scanFromJson(o: JSONObject, version: Int, fallbackVehicleId: Long): DtcScanEntity = DtcScanEntity(
        id = 0, timestampMs = o.reqLong("timestampMs"), storedCount = o.reqInt("storedCount"),
        pendingCount = o.reqInt("pendingCount"), permanentCount = o.reqInt("permanentCount"),
        freezeFrameAvailable = o.optBool("freezeFrameAvailable", false), warnings = o.optString("warnings", ""),
        clearEvent = o.optBool("clearEvent", false),
        vehicleId = o.reqVehicleId(version, fallbackVehicleId),
    )

    private fun recordFromJson(o: JSONObject): DtcRecordEntity = DtcRecordEntity(
        id = 0, scanId = 0, timestampMs = o.reqLong("timestampMs"), code = o.reqString("code"),
        description = o.reqString("description"), category = o.reqString("category"), severity = o.reqString("severity"),
        status = o.reqString("status"), known = o.optBool("known", false), likelyCauses = o.optString("likelyCauses", ""),
        nextChecks = o.optString("nextChecks", ""), freezeFrame = o.optNullableString("freezeFrame"),
    )

    private fun healthFromJson(o: JSONObject, version: Int, fallbackVehicleId: Long): HealthSnapshotEntity = HealthSnapshotEntity(
        id = 0, timestampMs = o.reqLong("timestampMs"), overall = o.reqInt("overall"), confidence = o.reqString("confidence"),
        confidencePercent = o.reqInt("confidencePercent"), criticalCount = o.reqInt("criticalCount"),
        summary = o.optString("summary", ""), categoriesJson = o.optString("categoriesJson", "[]"),
        criticalJson = o.optString("criticalJson", "[]"),
        vehicleId = o.reqVehicleId(version, fallbackVehicleId),
    )

    private fun maintenanceFromJson(o: JSONObject, version: Int, fallbackVehicleId: Long): MaintenanceItemEntity = MaintenanceItemEntity(
        id = 0, title = o.reqString("title"), detail = o.optString("detail", ""),
        dueAtMs = o.optNullableLong("dueAtMs"), dueOdometerKm = o.optFiniteDouble("dueOdometerKm"),
        completed = o.optBool("completed", false), completedAtMs = o.optNullableLong("completedAtMs"),
        createdAtMs = o.optNullableLong("createdAtMs") ?: 0L,
        vehicleId = o.reqVehicleId(version, fallbackVehicleId),
    )

    private fun alertFromJson(o: JSONObject, version: Int, fallbackVehicleId: Long): AlertEventEntity = AlertEventEntity(
        id = 0, timestampMs = o.reqLong("timestampMs"), key = o.reqString("key"), title = o.reqString("title"),
        message = o.reqString("message"), severity = o.reqString("severity"), acknowledged = o.optBool("acknowledged", false),
        vehicleId = o.reqVehicleId(version, fallbackVehicleId),
    )

    private fun customPidFromJson(o: JSONObject, version: Int, fallbackVehicleId: Long): CustomPidEntity {
        val mode = o.reqInt("mode")
        if (mode !in setOf(21, 22)) throw BackupException("Backup contains a custom PID with unsupported mode $mode (only 21/22 are allowed)")
        val pid = o.reqString("pid").trim().uppercase()
        if (pid.isEmpty() || pid.length > 8 || pid.any { it !in '0'..'9' && it !in 'A'..'F' }) {
            throw BackupException("Backup contains a custom PID with an invalid PID value '$pid'")
        }
        val name = o.reqString("name").trim()
        if (name.isEmpty()) throw BackupException("Backup contains a custom PID with an empty name")
        val formula = o.reqString("formula").trim()
        if (formula.isEmpty() || formula.length > 120) throw BackupException("Backup contains a custom PID with an invalid formula")
        val provenance = o.optString("provenance", "USER_ENTERED")
        if (provenance !in KnownProvenance) throw BackupException("Backup contains a custom PID with unknown provenance '$provenance'")
        return CustomPidEntity(
            id = 0,
            vehicleId = o.reqVehicleId(version, fallbackVehicleId),
            name = name.take(60), mode = mode, pid = pid,
            header = o.optString("header", "").trim().uppercase().take(16),
            formula = formula, unit = o.optString("unit", "").take(16),
            minValue = o.optFiniteDouble("minValue"), maxValue = o.optFiniteDouble("maxValue"),
            enabled = o.optBool("enabled", false), provenance = provenance,
            notes = o.optString("notes", "").take(240),
            createdAtMs = o.optLong("createdAtMs", 0L).coerceAtLeast(0L),
            updatedAtMs = o.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
        ).also {
            val min = it.minValue
            val max = it.maxValue
            if (min != null && max != null && (min.isNaN() || max.isNaN() || min > max)) {
                throw BackupException("Backup contains a custom PID with an invalid value range")
            }
        }
    }
}

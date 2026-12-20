package com.volt.autoscan.data.backup

import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.data.DtcScanEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.json.JSONObject
import java.util.Base64

class EncryptedBackupTest {
    private fun sampleDocument() = BackupDocument(
        exportedAtMs = 1_700_000_000_000L,
        appVersion = "1.0.1",
        vehicleLabel = "2011 Hyundai i20 PB 1.2 Kappa MPI",
        trips = listOf(
            TripEntity(
                startedAtMs = 1_000, endedAtMs = 61_000, durationSec = 60.0, drivingSec = 45.0, idleSec = 10.0,
                unclassifiedSec = 5.0, distanceKm = 0.8, avgSpeedKph = 30.0, maxSpeedKph = 48.0,
                fuelUsedL = 0.07, idleFuelL = 0.01, avgKmPerL = 11.4, estimatedCost = 7.35,
                connectionInterruptions = 0, fuelProvenance = "CALCULATED", fuelMethod = "MAF",
                confidence = "HIGH", fuelValidFraction = 1.0, dataQualityNote = "ok", createdAtMs = 62_000,
            )
        ),
        refuels = listOf(
            RefuelEntity(
                timestampMs = 2_000, litres = 30.0, pricePerLitre = 105.0, totalCost = 3150.0,
                odometerKm = 12_345.0, station = "Test station", notes = "full tank", fullTank = true,
            )
        ),
        scans = listOf(
            BackupScan(
                scan = DtcScanEntity(
                    timestampMs = 3_000, storedCount = 1, pendingCount = 0, permanentCount = 0,
                    freezeFrameAvailable = false, warnings = "", clearEvent = false,
                ),
                records = listOf(
                    DtcRecordEntity(
                        scanId = 0, timestampMs = 3_000, code = "P1A2B", description = "Description not available",
                        category = "Unknown", severity = "UNKNOWN", status = "Stored", known = false,
                    )
                ),
            )
        ),
        settings = mapOf("vehicle_name" to "Test car", "theme" to "NIGHT"),
    )

    private fun expectBackupFailure(block: () -> Unit): String {
        try {
            block()
        } catch (e: BackupException) {
            return e.message ?: ""
        }
        fail("Expected BackupException")
        return ""
    }

    @Test fun encryptedRoundTripPreservesDocumentAndHidesPlaintext() {
        val doc = sampleDocument()
        val envelope = EncryptedBackup.encode(doc, "correct horse battery", iterations = EncryptedBackup.MIN_ITERATIONS)
        assertTrue(EncryptedBackup.isEncrypted(envelope))
        assertFalse(envelope.contains("Hyundai"))
        assertFalse(envelope.contains("P1A2B"))
        assertFalse(envelope.contains("vehicle_name"))
        assertFalse(EncryptedBackup.isEncrypted(BackupCodec.encode(doc)))

        val restored = EncryptedBackup.decode(envelope, "correct horse battery")
        assertEquals(BackupCodec.encode(doc), BackupCodec.encode(restored))
        assertEquals(1, restored.trips.size)
        assertEquals("P1A2B", restored.scans.single().records.single().code)
        assertEquals("Test car", restored.settings["vehicle_name"])
    }

    @Test fun plaintextJsonBackupRemainsBackwardCompatible() {
        val doc = sampleDocument()
        val plain = BackupCodec.encode(doc)
        assertEquals(BackupCodec.encode(doc), BackupCodec.encode(EncryptedBackup.decode(plain)))
        // A password supplied for a plaintext file does not break backwards compatibility.
        assertEquals(BackupCodec.encode(doc), BackupCodec.encode(EncryptedBackup.decode(plain, "ignored")))
        // A legacy schema-v1 file without a vehicles array still decodes and maps rows to vehicle 1.
        val legacy = """{"format":"volt-autoscan-backup","schemaVersion":1,"exportedAtMs":1,"trips":[]}"""
        val legacyDoc = EncryptedBackup.decode(legacy)
        assertEquals(1, legacyDoc.schemaVersion)
        assertTrue(legacyDoc.vehicles.isEmpty())
    }

    @Test fun wrongPasswordIsRejectedWithoutData() {
        val envelope = EncryptedBackup.encode(sampleDocument(), "password-one", EncryptedBackup.MIN_ITERATIONS)
        val msg = expectBackupFailure { EncryptedBackup.decode(envelope, "password-two") }
        assertTrue(msg.contains("Incorrect password", ignoreCase = true))
        assertTrue(msg.contains("modified", ignoreCase = true) || msg.contains("corrupted", ignoreCase = true))
        val missing = expectBackupFailure { EncryptedBackup.decode(envelope, null) }
        assertTrue(missing.contains("password is required", ignoreCase = true))
    }

    @Test fun anyByteChangeInHeaderOrCiphertextFailsIntegrity() {
        val envelope = EncryptedBackup.encode(sampleDocument(), "password-one", EncryptedBackup.MIN_ITERATIONS)
        val obj = JSONObject(envelope)
        val sealed = Base64.getDecoder().decode(obj.getString("ciphertext"))
        sealed[0] = (sealed[0].toInt() xor 0x40).toByte()
        val tamperedCipher = JSONObject(envelope).put("ciphertext", Base64.getEncoder().encodeToString(sealed)).toString()
        assertTrue(expectBackupFailure { EncryptedBackup.decode(tamperedCipher, "password-one") }.contains("corrupted", ignoreCase = true))

        val salt = Base64.getDecoder().decode(obj.getString("salt"))
        salt[0] = (salt[0].toInt() xor 0x01).toByte()
        val tamperedSalt = JSONObject(envelope).put("salt", Base64.getEncoder().encodeToString(salt)).toString()
        expectBackupFailure { EncryptedBackup.decode(tamperedSalt, "password-one") }

        // Changing the claimed iteration count invalidates the authenticated AAD (and possibly key).
        val tamperedIterations = JSONObject(envelope).put("iterations", EncryptedBackup.MIN_ITERATIONS + 1).toString()
        expectBackupFailure { EncryptedBackup.decode(tamperedIterations, "password-one") }

        // Truncated ciphertext below tag size is rejected before decryption.
        val shortTag = JSONObject(envelope).put("ciphertext", Base64.getEncoder().encodeToString(ByteArray(8))).toString()
        assertTrue(expectBackupFailure { EncryptedBackup.decode(shortTag, "password-one") }.contains("malformed", ignoreCase = true))
    }

    @Test fun malformedAndUnsupportedEnvelopesAreRejectedClearly() {
        val good = JSONObject(EncryptedBackup.encode(sampleDocument(), "password-one", EncryptedBackup.MIN_ITERATIONS))
        assertTrue(expectBackupFailure { EncryptedBackup.decode("{not json", "password-one") }.contains("not valid JSON", ignoreCase = true))
        expectBackupFailure { EncryptedBackup.decode(good.put("version", 2).toString(), "password-one") }
        expectBackupFailure { EncryptedBackup.decode(good.put("kdf", "MD5").toString(), "password-one") }
        expectBackupFailure { EncryptedBackup.decode(good.put("cipher", "AES-ECB").toString(), "password-one") }
        expectBackupFailure { EncryptedBackup.decode(good.put("iterations", 1).toString(), "password-one") }
        expectBackupFailure { EncryptedBackup.decode(good.put("salt", "!!!" ).toString(), "password-one") }
        expectBackupFailure { EncryptedBackup.decode(good.remove("ciphertext").toString(), "password-one") }
    }

    @Test fun freshSaltAndIvMakeEveryEncryptionUnique() {
        val doc = sampleDocument()
        val a = JSONObject(EncryptedBackup.encode(doc, "password-one", EncryptedBackup.MIN_ITERATIONS))
        val b = JSONObject(EncryptedBackup.encode(doc, "password-one", EncryptedBackup.MIN_ITERATIONS))
        assertNotEquals(a.getString("salt"), b.getString("salt"))
        assertNotEquals(a.getString("iv"), b.getString("iv"))
        assertNotEquals(a.getString("ciphertext"), b.getString("ciphertext"))
        assertEquals(16, Base64.getDecoder().decode(a.getString("salt")).size)
        assertEquals(12, Base64.getDecoder().decode(a.getString("iv")).size)
        // Both decrypt to the same document despite different nonces.
        assertEquals(
            BackupCodec.encode(EncryptedBackup.decode(a.toString(), "password-one")),
            BackupCodec.encode(EncryptedBackup.decode(b.toString(), "password-one")),
        )
    }

    @Test fun passwordPolicyAndIterationBoundsAreEnforcedForEncryption() {
        val doc = sampleDocument()
        assertTrue(expectBackupFailure { EncryptedBackup.encode(doc, "short", EncryptedBackup.MIN_ITERATIONS) }.contains("at least"))
        assertTrue(expectBackupFailure { EncryptedBackup.encode(doc, "long-enough", 999) }.contains("out of range"))
        assertTrue(expectBackupFailure { EncryptedBackup.encode(doc, "long-enough", 9_999_999) }.contains("out of range"))
        // Default iterations are strong and inside the accepted bounds.
        assertTrue(EncryptedBackup.DEFAULT_ITERATIONS in EncryptedBackup.MIN_ITERATIONS..EncryptedBackup.MAX_ITERATIONS)
    }

    @Test fun backupBase64MatchesRfcVectorsAndRejectsMalformedInput() {
        val vectors = mapOf(
            "" to "",
            "f" to "Zg==",
            "fo" to "Zm8=",
            "foo" to "Zm9v",
            "foob" to "Zm9vYg==",
            "fooba" to "Zm9vYmE=",
            "foobar" to "Zm9vYmFy",
        )
        for ((plain, encoded) in vectors) {
            assertEquals(encoded, BackupBase64.encodeToString(plain.toByteArray(Charsets.UTF_8)))
            assertEquals(plain, String(BackupBase64.decode(encoded), Charsets.UTF_8))
        }
        val random = kotlin.random.Random(42)
        for (size in 0..130) {
            val bytes = random.nextBytes(size)
            assertEquals(size, BackupBase64.decode(BackupBase64.encodeToString(bytes)).size)
            assertTrue(bytes.contentEquals(BackupBase64.decode(BackupBase64.encodeToString(bytes))))
        }
        for (bad in listOf("A", "AA", "AAAAA", "A===", "====", "TQ=A", "TQ==AAAA", "TQ=", "T===", "!!!!", "TQ==\n")) {
            try {
                BackupBase64.decode(bad)
                org.junit.Assert.fail("Expected malformed base64 to be rejected: $bad")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test fun defaultIterationsRoundTripWorks() {
        val doc = sampleDocument()
        val envelope = EncryptedBackup.encode(doc, "a-strong-passphrase")
        assertEquals(
            BackupCodec.encode(doc),
            BackupCodec.encode(EncryptedBackup.decode(envelope, "a-strong-passphrase")),
        )
    }
}

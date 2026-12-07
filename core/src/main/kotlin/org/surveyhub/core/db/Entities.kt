package org.surveyhub.core.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Delivery lifecycle of a locally-stored submission. */
enum class DeliveryState { PENDING, DELIVERING, DELIVERED }

/**
 * A completed survey (or segment) stored locally *before* any radio activity
 * (local-storage-first). `answersJson` holds the raw coded-answer payload
 * verbatim; `txnId` is the 22-char hex dedup key.
 */
@Entity(tableName = "submissions")
data class SubmissionEntity(
    @PrimaryKey val txnId: String,
    val deviceId: Int,
    val patientId: String,
    val surveyCode: String,
    val segIndex: Int,
    val segTotal: Int,
    val answersJson: String,
    val completedAt: Long,
    val state: String,
)

/**
 * A roster row. Keyed by (clinicDate, clinician, patientId) so the Hub can hold
 * several dated rosters at once (several clinicians per date allowed) and a
 * patient may recur across dates. On patient tablets `clinicDate` is "": they
 * store the date-agnostic union of all patients, purely for login lookup.
 */
@Entity(tableName = "roster_patients", primaryKeys = ["clinicDate", "clinician", "patientId"])
data class RosterPatientEntity(
    val patientId: String,
    val name: String,
    /** Survey set id from `config/survey-sets.json`. */
    val surveySet: String,
    /** Language code for this patient's surveys ("" = clinic default). */
    val language: String = "",
    /** Row order within its file, so the dashboard lists patients in file order. */
    val orderIndex: Int = 0,
    /** ISO clinic date ("" = patient-side union). */
    val clinicDate: String = "",
    /** Clinician label from the roster ("" = none; Hub-side only). */
    val clinician: String = "",
)

/** Single-row table (id always 0) holding the current roster version. */
@Entity(tableName = "roster_meta")
data class RosterMeta(
    @PrimaryKey val id: Int = 0,
    val version: Int,
)

/** Persisted monotonic AES-GCM nonce counter, one row per device. */
@Entity(tableName = "nonce_counter")
data class NonceCounter(
    @PrimaryKey val deviceId: Int,
    val lastCounter: Long,
)

/**
 * Relay mesh (patient side): a sealed blob held for a tablet farther from the
 * Hub. [id] is the blob's sorted txn keys joined, so the same blob is stored
 * once. Deleted as soon as the Hub's ack for every txn in it arrives.
 */
@Entity(tableName = "relay_blobs")
class RelayBlobEntity(
    @PrimaryKey val id: String,
    val origin: Int,
    /** Comma-joined txn keys. */
    val txnKeys: String,
    val blob: ByteArray,
    val receivedAt: Long,
)

/** Relay mesh: a Hub ack for another tablet, passed outward until it expires. */
@Entity(tableName = "relay_acks")
data class RelayAckEntity(
    @PrimaryKey val txnKey: String,
    val ackedAt: Long,
)

/** Relay mesh: the Hub's sealed roster as last received (single row, id 0). */
@Entity(tableName = "relay_roster")
class RelayRosterEntity(
    @PrimaryKey val id: Int = 0,
    val blob: ByteArray,
)

package org.surveyhub.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SubmissionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(submission: SubmissionEntity)

    @Query("SELECT * FROM submissions WHERE state = :state ORDER BY completedAt")
    suspend fun byState(state: String): List<SubmissionEntity>

    @Query("SELECT * FROM submissions WHERE txnId = :txnId")
    suspend fun byId(txnId: String): SubmissionEntity?

    @Query("UPDATE submissions SET state = :state WHERE txnId = :txnId")
    suspend fun setState(txnId: String, state: String)

    /** Patient side: drop rows the Hub has confirmed (ACK) — no PHI lingers post-delivery. */
    @Query("DELETE FROM submissions WHERE txnId IN (:txnIds)")
    suspend fun deleteByIds(txnIds: List<String>)

    /** Patient side: purge any legacy rows in a given state (e.g. stale DELIVERED from old builds). */
    @Query("DELETE FROM submissions WHERE state = :state")
    suspend fun deleteByState(state: String)

    /** Hub side: purge a day's submissions when its export folder is removed. */
    @Query("DELETE FROM submissions WHERE completedAt >= :startMs AND completedAt < :endMs")
    suspend fun deleteByDay(startMs: Long, endMs: Long)

    /** Reactive queue view for the Hub dashboard (updates within a second). */
    @Query("SELECT * FROM submissions ORDER BY completedAt")
    fun observeAll(): Flow<List<SubmissionEntity>>

    /** One-shot snapshot for the export writer. */
    @Query("SELECT * FROM submissions ORDER BY completedAt")
    suspend fun all(): List<SubmissionEntity>
}

@Dao
interface RosterDao {
    /** Login lookup (patient side, date-agnostic union): first match for the id. */
    @Query("SELECT * FROM roster_patients WHERE patientId = :patientId LIMIT 1")
    suspend fun lookupByPatientId(patientId: String): RosterPatientEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(patients: List<RosterPatientEntity>)

    @Query("DELETE FROM roster_patients")
    suspend fun clear()

    @Query("SELECT * FROM roster_patients ORDER BY clinicDate, clinician, orderIndex")
    suspend fun all(): List<RosterPatientEntity>

    /** Reactive roster (date, then clinician, then file order) so the dashboard updates on import. */
    @Query("SELECT * FROM roster_patients ORDER BY clinicDate, clinician, orderIndex")
    fun observeByOrder(): Flow<List<RosterPatientEntity>>
}

@Dao
interface MetaDao {
    @Query("SELECT version FROM roster_meta WHERE id = 0")
    suspend fun rosterVersion(): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setRosterMeta(meta: RosterMeta)
}

@Dao
interface NonceDao {
    @Query("SELECT lastCounter FROM nonce_counter WHERE deviceId = :deviceId")
    suspend fun lastCounter(deviceId: Int): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun set(counter: NonceCounter)
}

@Dao
interface RelayDao {
    @Query("SELECT * FROM relay_blobs ORDER BY receivedAt")
    suspend fun blobs(): List<RelayBlobEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addBlob(blob: RelayBlobEntity)

    @Query("DELETE FROM relay_blobs WHERE id IN (:ids)")
    suspend fun deleteBlobs(ids: List<String>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addAcks(acks: List<RelayAckEntity>)

    @Query("SELECT txnKey FROM relay_acks WHERE ackedAt >= :since")
    suspend fun acksSince(since: Long): List<String>

    @Query("DELETE FROM relay_acks WHERE ackedAt < :before")
    suspend fun deleteAcksBefore(before: Long)

    @Query("SELECT * FROM relay_roster WHERE id = 0")
    suspend fun roster(): RelayRosterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setRoster(roster: RelayRosterEntity)
}

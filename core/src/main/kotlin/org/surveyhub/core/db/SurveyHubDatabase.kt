package org.surveyhub.core.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SubmissionEntity::class,
        RosterPatientEntity::class,
        RosterMeta::class,
        NonceCounter::class,
        RelayBlobEntity::class,
        RelayAckEntity::class,
        RelayRosterEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class SurveyHubDatabase : RoomDatabase() {
    abstract fun submissions(): SubmissionDao
    abstract fun roster(): RosterDao
    abstract fun meta(): MetaDao
    abstract fun nonces(): NonceDao
    abstract fun relay(): RelayDao

    companion object {
        fun open(context: Context, name: String = "surveyhub.db"): SurveyHubDatabase =
            Room.databaseBuilder(context, SurveyHubDatabase::class.java, name)
                // Schema changes need a Migration once you hold real data; until then a
                // version bump simply recreates the database.
                .fallbackToDestructiveMigration()
                .build()

        /** In-memory instance for instrumented tests. */
        fun inMemory(context: Context): SurveyHubDatabase =
            Room.inMemoryDatabaseBuilder(context, SurveyHubDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}

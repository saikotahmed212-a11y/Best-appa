package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProxyEntity::class,
        SessionEntity::class,
        ScheduleEntity::class,
        ActivityLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AutoPilotDatabase : RoomDatabase() {
    abstract fun dao(): AutoPilotDao

    companion object {
        const val DB_NAME = "autopilot_v7_vault.db"

        @Volatile
        private var INSTANCE: AutoPilotDatabase? = null

        fun getInstance(context: Context): AutoPilotDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AutoPilotDatabase::class.java,
                    DB_NAME
                ).build().also { INSTANCE = it }
            }
        }
    }
}

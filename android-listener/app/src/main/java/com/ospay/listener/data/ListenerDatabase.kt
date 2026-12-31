package com.ospay.listener.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [PendingEventEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class ListenerDatabase : RoomDatabase() {
    abstract fun pendingEventDao(): PendingEventDao

    companion object {
        private const val DB_NAME = "listener_offline_queue.db"

        @Volatile
        private var instance: ListenerDatabase? = null

        fun getInstance(context: Context): ListenerDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ListenerDatabase::class.java,
                    DB_NAME,
                )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { instance = it }
            }
        }
    }
}

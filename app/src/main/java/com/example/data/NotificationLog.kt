package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "notification_logs")
data class NotificationLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val title: String?,
    val text: String?,
    val timestamp: Long = System.currentTimeMillis(),
    val status: String // "INTERCEPTED", "SEEN", "IGNORED"
)

@Dao
interface NotificationLogDao {
    @Query("SELECT * FROM notification_logs ORDER BY timestamp DESC")
    fun getAllLogs(): Flow<List<NotificationLog>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: NotificationLog): Long

    @Query("UPDATE notification_logs SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String)

    @Query("DELETE FROM notification_logs")
    suspend fun clearLogs()
}

@Database(entities = [NotificationLog::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun notificationLogDao(): NotificationLogDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "notipop_database"
                ).build()
                INSTANCE = instance
                instance
            }
        }
    }
}

class NotificationRepository(private val dao: NotificationLogDao) {
    val allLogs: Flow<List<NotificationLog>> = dao.getAllLogs()

    suspend fun insert(log: NotificationLog): Long {
        return dao.insertLog(log)
    }

    suspend fun updateStatus(id: Long, status: String) {
        dao.updateStatus(id, status)
    }

    suspend fun clearAll() {
        dao.clearLogs()
    }
}

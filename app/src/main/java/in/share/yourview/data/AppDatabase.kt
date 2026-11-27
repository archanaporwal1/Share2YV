package `in`.share.yourview.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class TransferConverters {
    @TypeConverter
    fun fromStatus(status: TransferStatus): String = status.name

    @TypeConverter
    fun toStatus(value: String): TransferStatus =
        runCatching { TransferStatus.valueOf(value) }.getOrDefault(TransferStatus.FAILED)
}

@Database(entities = [TransferRecordEntity::class], version = 1, exportSchema = false)
@TypeConverters(TransferConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transferDao(): TransferDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "share2yv_transfers.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

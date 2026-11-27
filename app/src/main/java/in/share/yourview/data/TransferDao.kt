package `in`.share.yourview.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransferDao {
    @Query("SELECT * FROM transfer_records ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<TransferRecordEntity>>

    @Query("SELECT * FROM transfer_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TransferRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrReplace(record: TransferRecordEntity)

    @Query(
        "UPDATE transfer_records SET status = :status, serverFilePath = :serverFilePath, errorMessage = :errorMessage WHERE id = :id"
    )
    suspend fun updateStatus(
        id: String,
        status: TransferStatus,
        serverFilePath: String?,
        errorMessage: String?
    )

    @Query("DELETE FROM transfer_records WHERE status = 'SENT'")
    suspend fun deleteCompleted()

    @Query("DELETE FROM transfer_records WHERE id = :id")
    suspend fun deleteById(id: String)
}

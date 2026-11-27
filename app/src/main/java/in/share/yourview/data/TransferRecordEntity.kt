package `in`.share.yourview.data

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class TransferStatus {
    QUEUED,
    UPLOADING,
    SENT,
    FAILED
}

@Entity(tableName = "transfer_records")
data class TransferRecordEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val localFilePath: String,
    val targetPin: String,
    val status: TransferStatus,
    val serverFilePath: String? = null,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

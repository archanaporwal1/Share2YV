package `in`.share.yourview

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import `in`.share.yourview.data.AppDatabase
import `in`.share.yourview.data.PendingShareQueue
import `in`.share.yourview.data.PinParser
import `in`.share.yourview.data.PinPreferencesStore
import `in`.share.yourview.data.ShareStagingHelper
import `in`.share.yourview.data.StagedFileItem
import `in`.share.yourview.data.TransferRecordEntity
import `in`.share.yourview.data.TransferStatus
import `in`.share.yourview.worker.UploadWorker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Translucent zero-tap receiver for Android's Share Sheet (ACTION_SEND / ACTION_SEND_MULTIPLE).
 *
 * When a Desktop PIN is already paired and Zero-Tap Instant Send is enabled, this activity
 * stages all shared images, documents, PDFs, or text notes, dispatches WorkManager uploads
 * directly to https://yourview.in/share/upload.php, shows a brief Toast, and finishes immediately
 * so the user never leaves their WhatsApp chat.
 *
 * If no PIN is paired yet (or Instant Send is turned off), it forwards staged items to MainActivity.
 */
class ShareBridgeActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        processShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        processShareIntent(intent)
    }

    private fun processShareIntent(incoming: Intent?) {
        if (incoming == null) {
            finish()
            return
        }
        val action = incoming.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
            finish()
            return
        }

        val appContext = applicationContext
        lifecycleScope.launch {
            val stagedItems = mutableListOf<StagedFileItem>()
            val collectedUris = linkedSetOf<Uri>()

            when (action) {
                Intent.ACTION_SEND -> {
                    getParcelableUriExtra(incoming, Intent.EXTRA_STREAM)?.let { collectedUris.add(it) }
                    collectClipDataUris(incoming, collectedUris)
                    for (uri in collectedUris) {
                        ShareStagingHelper.stageUri(appContext, uri)?.let { stagedItems.add(it) }
                    }
                    val sharedText = extractSharedText(incoming)
                    if (!sharedText.isNullOrBlank() &&
                        collectedUris.none { it.toString() == sharedText } &&
                        stagedItems.none { it.displayName == sharedText }
                    ) {
                        stagedItems.add(ShareStagingHelper.stageTextNote(appContext, sharedText))
                    }
                }
                Intent.ACTION_SEND_MULTIPLE -> {
                    collectedUris.addAll(getParcelableUriListExtra(incoming, Intent.EXTRA_STREAM))
                    collectClipDataUris(incoming, collectedUris)
                    for (uri in collectedUris) {
                        ShareStagingHelper.stageUri(appContext, uri)?.let { stagedItems.add(it) }
                    }
                    val extraText = extractSharedText(incoming)
                    if (!extraText.isNullOrBlank() &&
                        collectedUris.none { it.toString() == extraText } &&
                        stagedItems.none { it.displayName == extraText }
                    ) {
                        stagedItems.add(ShareStagingHelper.stageTextNote(appContext, extraText))
                    }
                }
            }

            if (stagedItems.isEmpty()) {
                Toast.makeText(appContext, "Nothing readable to send to Share2YV", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }

            val prefs = PinPreferencesStore(appContext).preferencesFlow.first()
            val activePin = prefs.activePin

            if (PinParser.isValidPin(activePin) && prefs.instantShareEnabled) {
                val dao = AppDatabase.getInstance(appContext).transferDao()
                val now = System.currentTimeMillis()
                stagedItems.forEachIndexed { idx, item ->
                    val transferId = UUID.randomUUID().toString()
                    dao.insertOrReplace(
                        TransferRecordEntity(
                            id = transferId,
                            fileName = item.displayName,
                            mimeType = item.mimeType,
                            sizeBytes = item.sizeBytes,
                            localFilePath = item.localFilePath,
                            targetPin = activePin,
                            status = TransferStatus.QUEUED,
                            createdAtEpochMs = now + idx
                        )
                    )
                    UploadWorker.enqueue(
                        context = appContext,
                        transferId = transferId,
                        pin = activePin,
                        localFilePath = item.localFilePath,
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        sizeBytes = item.sizeBytes
                    )
                }

                val summary = if (stagedItems.size == 1) {
                    "Share2YV: Sending ${stagedItems.first().displayName} to Desktop $activePin"
                } else {
                    "Share2YV: Sending ${stagedItems.size} files to Desktop $activePin"
                }
                Toast.makeText(appContext, summary, Toast.LENGTH_LONG).show()
                finish()
            } else {
                // Not paired yet or user prefers manual review/ZIP -> hand off staged files to MainActivity
                PendingShareQueue.enqueue(stagedItems)
                val mainIntent = Intent(this@ShareBridgeActivity, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivity(mainIntent)
                finish()
            }
        }
    }

    private fun extractSharedText(intent: Intent): String? {
        val extra = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
        if (!extra.isNullOrEmpty()) return extra
        val clip = intent.clipData ?: return null
        for (i in 0 until clip.itemCount) {
            val text = clip.getItemAt(i)?.text?.toString()?.trim()
            if (!text.isNullOrEmpty()) return text
        }
        return null
    }

    private fun collectClipDataUris(intent: Intent, out: MutableSet<Uri>) {
        val clip = intent.clipData ?: return
        for (i in 0 until clip.itemCount) {
            clip.getItemAt(i)?.uri?.let { out.add(it) }
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUriExtra(intent: Intent, key: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUriListExtra(intent: Intent, key: String): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(key).orEmpty()
        }
    }
}

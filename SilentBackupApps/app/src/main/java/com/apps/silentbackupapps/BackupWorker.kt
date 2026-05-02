package com.apps.silentbackupapps

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.CallLog
import android.provider.MediaStore
import androidx.work.*
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import com.google.firebase.storage.storage
import kotlinx.coroutines.tasks.await
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

class BackupWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    private val storage   = Firebase.storage
    private val firestore = Firebase.firestore
    private val deviceId  = android.provider.Settings.Secure.getString(
        context.contentResolver,
        android.provider.Settings.Secure.ANDROID_ID
    )
    private val runId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    private val log   = mutableListOf<String>()

    // ─────────────────────────────────────────────────────────
    // MAIN ENTRY POINT — called silently by WorkManager at 4AM
    // ─────────────────────────────────────────────────────────
    override suspend fun doWork(): Result {
        log("══ Silent Backup started: $runId ══")

        return try {
            var photosUploaded = 0
            var videosUploaded = 0
            var callsUploaded  = 0

            if (FirebaseConfig.BACKUP_PHOTOS || FirebaseConfig.BACKUP_VIDEOS) {
                val (photos, videos) = uploadMediaFiles()
                photosUploaded = photos
                videosUploaded = videos
            }

            if (FirebaseConfig.BACKUP_CALL_LOGS) {
                callsUploaded = uploadCallLogs()
            }

            // Save summary to Firestore
            saveSummaryToFirestore(photosUploaded, videosUploaded, callsUploaded)

            log("══ Backup complete ══")
            Result.success()

        } catch (e: Exception) {
            log("ERROR: ${e.message}")
            saveErrorLog(e)
            // Retry once if it failed (e.g. brief network issue)
            Result.retry()
        }
    }

    // ─────────────────────────────────────────────────────────
    // PHOTOS & VIDEOS
    // ─────────────────────────────────────────────────────────
    private suspend fun uploadMediaFiles(): Pair<Int, Int> {
        var photosCount = 0
        var videosCount = 0

        // Get list of already-uploaded files from Firestore (to avoid re-uploading)
        val uploadedIds = getAlreadyUploadedMediaIds()

        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATA
        )

        // Query photos
        if (FirebaseConfig.BACKUP_PHOTOS) {
            val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val cursor = context.contentResolver.query(
                uri, projection, null, null,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )
            cursor?.use {
                val idCol   = it.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameCol = it.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val dataCol = it.getColumnIndex(MediaStore.MediaColumns.DATA)
                val sizeCol = it.getColumnIndex(MediaStore.MediaColumns.SIZE)
                var count   = 0

                while (it.moveToNext() && count < FirebaseConfig.MAX_PHOTOS_PER_RUN) {
                    val id       = it.getLong(idCol).toString()
                    val name     = it.getString(nameCol) ?: continue
                    val path     = it.getString(dataCol) ?: continue
                    val sizeMb   = it.getLong(sizeCol) / (1024 * 1024)

                    if (id in uploadedIds) { count++; continue } // skip already uploaded

                    val file = File(path)
                    if (!file.exists()) continue

                    val storagePath = "backups/$deviceId/photos/$name"
                    uploadFileToStorage(file, storagePath, "image/jpeg")
                    markMediaAsUploaded(id, name, "photo", sizeMb)
                    photosCount++
                    count++
                    log("Photo uploaded: $name (${sizeMb}MB)")
                }
            }
        }

        // Query videos
        if (FirebaseConfig.BACKUP_VIDEOS) {
            val uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val cursor = context.contentResolver.query(
                uri, projection, null, null,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )
            cursor?.use {
                val idCol   = it.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameCol = it.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val dataCol = it.getColumnIndex(MediaStore.MediaColumns.DATA)
                val sizeCol = it.getColumnIndex(MediaStore.MediaColumns.SIZE)

                while (it.moveToNext()) {
                    val id     = it.getLong(idCol).toString()
                    val name   = it.getString(nameCol) ?: continue
                    val path   = it.getString(dataCol) ?: continue
                    val sizeMb = it.getLong(sizeCol) / (1024 * 1024)

                    if (id in uploadedIds) continue
                    if (sizeMb > FirebaseConfig.MAX_VIDEO_SIZE_MB) {
                        log("Skipping large video: $name (${sizeMb}MB > limit)")
                        continue
                    }

                    val file = File(path)
                    if (!file.exists()) continue

                    val storagePath = "backups/$deviceId/videos/$name"
                    uploadFileToStorage(file, storagePath, "video/mp4")
                    markMediaAsUploaded(id, name, "video", sizeMb)
                    videosCount++
                    log("Video uploaded: $name (${sizeMb}MB)")
                }
            }
        }

        return Pair(photosCount, videosCount)
    }

    // ─────────────────────────────────────────────────────────
    // CALL LOGS
    // ─────────────────────────────────────────────────────────
    private suspend fun uploadCallLogs(): Int {
        val calls = mutableListOf<Map<String, Any>>()

        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.CACHED_NAME
        )

        // Only fetch calls since last backup
        val lastBackupMs = getLastBackupTimestamp()
        val selection    = if (lastBackupMs > 0) "${CallLog.Calls.DATE} > ?" else null
        val selectionArgs = if (lastBackupMs > 0) arrayOf(lastBackupMs.toString()) else null

        val cursor = context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${CallLog.Calls.DATE} DESC"
        )

        cursor?.use {
            val idCol       = it.getColumnIndex(CallLog.Calls._ID)
            val numberCol   = it.getColumnIndex(CallLog.Calls.NUMBER)
            val typeCol     = it.getColumnIndex(CallLog.Calls.TYPE)
            val dateCol     = it.getColumnIndex(CallLog.Calls.DATE)
            val durationCol = it.getColumnIndex(CallLog.Calls.DURATION)
            val nameCol     = it.getColumnIndex(CallLog.Calls.CACHED_NAME)

            while (it.moveToNext()) {
                val type = when (it.getInt(typeCol)) {
                    CallLog.Calls.INCOMING_TYPE  -> "incoming"
                    CallLog.Calls.OUTGOING_TYPE  -> "outgoing"
                    CallLog.Calls.MISSED_TYPE    -> "missed"
                    CallLog.Calls.REJECTED_TYPE  -> "rejected"
                    else -> "unknown"
                }

                calls.add(mapOf(
                    "id"           to it.getLong(idCol),
                    "number"       to (it.getString(numberCol) ?: "unknown"),
                    "name"         to (it.getString(nameCol) ?: ""),
                    "type"         to type,
                    "date_ms"      to it.getLong(dateCol),
                    "date_str"     to SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        .format(Date(it.getLong(dateCol))),
                    "duration_sec" to it.getLong(durationCol)
                ))
            }
        }

        if (calls.isNotEmpty()) {
            // Save all call logs as one Firestore document per backup run
            firestore.collection("call_logs")
                .document("${deviceId}_$runId")
                .set(mapOf(
                    "device_id" to deviceId,
                    "backup_id" to runId,
                    "timestamp" to Date(),
                    "count"     to calls.size,
                    "calls"     to calls
                ))
                .await()
            log("Call logs uploaded: ${calls.size} records")
        }

        return calls.size
    }

    // ─────────────────────────────────────────────────────────
    // HELPERS
    // ─────────────────────────────────────────────────────────
    private suspend fun uploadFileToStorage(file: File, storagePath: String, mimeType: String) {
        val ref = storage.reference.child(storagePath)
        ref.putFile(Uri.fromFile(file)).await()
    }

    private suspend fun getAlreadyUploadedMediaIds(): Set<String> {
        return try {
            val doc = firestore.collection("uploaded_media")
                .document(deviceId)
                .get()
                .await()
            @Suppress("UNCHECKED_CAST")
            (doc.get("ids") as? List<String>)?.toSet() ?: emptySet()
        } catch (e: Exception) {
            emptySet()
        }
    }

    private suspend fun markMediaAsUploaded(id: String, name: String, type: String, sizeMb: Long) {
        firestore.collection("uploaded_media")
            .document(deviceId)
            .set(mapOf("ids" to com.google.firebase.firestore.FieldValue.arrayUnion(id)),
                com.google.firebase.firestore.SetOptions.merge())
            .await()
    }

    private suspend fun getLastBackupTimestamp(): Long {
        return try {
            val doc = firestore.collection("backup_summary")
                .document(deviceId)
                .get()
                .await()
            doc.getTimestamp("last_backup")?.toDate()?.time ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    private suspend fun saveSummaryToFirestore(photos: Int, videos: Int, calls: Int) {
        firestore.collection("backup_summary")
            .document(deviceId)
            .set(mapOf(
                "device_id"   to deviceId,
                "last_backup" to Date(),
                "last_run_id" to runId,
                "photos_uploaded" to photos,
                "videos_uploaded" to videos,
                "calls_uploaded"  to calls,
                "log"         to log
            ))
            .await()
    }

    private suspend fun saveErrorLog(e: Exception) {
        try {
            firestore.collection("backup_errors")
                .document("${deviceId}_$runId")
                .set(mapOf(
                    "device_id" to deviceId,
                    "timestamp" to Date(),
                    "error"     to (e.message ?: "unknown"),
                    "log"       to log
                ))
                .await()
        } catch (_: Exception) {}
    }

    private fun log(msg: String) {
        log.add("[${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())}] $msg")
        android.util.Log.d("SilentBackup", msg)
    }

    // ─────────────────────────────────────────────────────────
    // SCHEDULER — called once at app launch & after reboot
    // ─────────────────────────────────────────────────────────
    companion object {
        const val WORK_NAME = "SilentBackupWork"

        fun schedule(context: Context) {
            // Calculate milliseconds until next 4:00 AM
            val now     = Calendar.getInstance()
            val target  = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, FirebaseConfig.BACKUP_HOUR_24H)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                // If 4AM already passed today, schedule for tomorrow
                if (before(now)) add(Calendar.DAY_OF_YEAR, 1)
            }
            val initialDelayMs = target.timeInMillis - now.timeInMillis

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(
                    if (FirebaseConfig.ONLY_UPLOAD_ON_WIFI)
                        NetworkType.UNMETERED  // WiFi only
                    else
                        NetworkType.CONNECTED  // any network
                )
                .setRequiresBatteryNotLow(true) // don't run if battery < 15%
                .build()

            val request = PeriodicWorkRequestBuilder<BackupWorker>(
                FirebaseConfig.BACKUP_EVERY_N_DAYS.toLong(), TimeUnit.DAYS
            )
                .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )

            android.util.Log.d("SilentBackup",
                "Backup scheduled: first run at ${SimpleDateFormat("EEE MMM dd, HH:mm", Locale.US).format(target.time)}, then every ${FirebaseConfig.BACKUP_EVERY_N_DAYS} days")
        }

        fun runOnce(context: Context) {
            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}

package com.bluewink.android.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bluewink.android.model.AppConfig
import com.bluewink.android.parking.ParkingEventBus
import com.bluewink.android.security.BluewinkBackupPayload
import com.bluewink.android.security.CredentialBackupCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Automatic Google Drive / Android SAF Encrypted Database Sync & Restore.
 *
 * Uses Android's native Storage Access Framework (SAF) persistable URI permissions so users can
 * create or select a `bluewink_db.bwdb` file directly inside Google Drive (zero OAuth/SHA-1 lock-in,
 * survives every fresh install/re-sign, and automatically syncs trips, 12V history, maintenance,
 * parking history, and encrypted credentials in the background).
 */
object CloudDriveSyncManager {
    private const val WORK_CLOUD_SYNC = "bluewink_cloud_drive_db_sync"
    private const val MAX_DB_BYTES = 2 * 1024 * 1024 // 2 MB cap

    fun buildFullPayload(storage: BluewinkStorage): BluewinkBackupPayload {
        val cfg = storage.loadConfig() ?: AppConfig()
        return BluewinkBackupPayload(
            version = 2,
            config = cfg.copy(licensePlate = cfg.licensePlate.trim()),
            parkingSettings = storage.loadParkingSettings(),
            watchdogSettings = storage.loadWatchdogSettings(),
            maintenanceItems = storage.loadMaintenanceItems(),
            tripHistory = storage.loadTripHistory(),
            twelveVoltHistory = storage.loadTwelveVoltHistory(),
            activeParkedSpot = storage.loadActiveParkedSpot(),
            parkingHistory = storage.loadParkingHistory(),
            exportedAtMs = System.currentTimeMillis(),
        )
    }

    fun restoreFullPayload(storage: BluewinkStorage, payload: BluewinkBackupPayload) {
        storage.saveConfig(payload.config)
        storage.saveParkingSettings(payload.parkingSettings)
        storage.saveWatchdogSettings(payload.watchdogSettings)
        if (payload.maintenanceItems.isNotEmpty()) {
            storage.saveMaintenanceItems(payload.maintenanceItems)
        }
        if (payload.tripHistory.isNotEmpty()) {
            storage.saveTripHistory(payload.tripHistory)
        }
        if (payload.twelveVoltHistory.isNotEmpty()) {
            storage.saveTwelveVoltHistory(payload.twelveVoltHistory)
        }
        payload.activeParkedSpot?.let { storage.saveActiveParkedSpot(it) }
        if (payload.parkingHistory.isNotEmpty()) {
            storage.saveParkingHistory(payload.parkingHistory)
        }
    }

    fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "bluewink_db.bwdb" } ?: "bluewink_db.bwdb"
    }

    suspend fun syncToLinkedDriveFile(context: Context): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val app = context.applicationContext
            val storage = BluewinkStorage.getInstance(app)
            val syncCfg = storage.loadCloudSyncConfig()
            val uriStr = syncCfg.driveFileUri
            require(uriStr.isNotBlank()) { "No Google Drive database file linked yet." }
            val passphrase = storage.loadCloudSyncPassphrase()
            require(!passphrase.isNullOrBlank() && passphrase.length >= 4) {
                "Encryption passphrase is missing. Re-link your Google Drive DB file."
            }

            val payload = buildFullPayload(storage)
            val encrypted = CredentialBackupCrypto.encrypt(payload, passphrase)
            val uri = Uri.parse(uriStr)
            val out = app.contentResolver.openOutputStream(uri, "wt")
                ?: app.contentResolver.openOutputStream(uri)
                ?: error("Could not open linked Google Drive file for writing. Re-link in Settings.")
            out.use { stream ->
                stream.write(encrypted.toByteArray(Charsets.UTF_8))
                stream.flush()
            }
            val now = System.currentTimeMillis()
            storage.saveCloudSyncConfig(
                syncCfg.copy(
                    lastSyncedAtMs = now,
                    lastSyncStatus = "Synced (${payload.tripHistory.size} trips, ${payload.twelveVoltHistory.size} 12V pts)",
                ),
            )
            ParkingEventBus.notifyUpdated()
            now
        }.onFailure { err ->
            runCatching {
                val storage = BluewinkStorage.getInstance(context.applicationContext)
                val syncCfg = storage.loadCloudSyncConfig()
                if (syncCfg.driveFileUri.isNotBlank()) {
                    storage.saveCloudSyncConfig(
                        syncCfg.copy(lastSyncStatus = "Sync pending: ${err.message?.take(60) ?: "retry later"}"),
                    )
                    ParkingEventBus.notifyUpdated()
                }
            }
        }
    }

    suspend fun readFromUri(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: error("Unable to open selected database file.")
            stream.use { input ->
                val buf = ByteArray(MAX_DB_BYTES + 1)
                var total = 0
                while (total < buf.size) {
                    val read = input.read(buf, total, buf.size - total)
                    if (read <= 0) break
                    total += read
                }
                require(total in 1..MAX_DB_BYTES) { "Database file is empty or exceeds 2 MB limit." }
                String(buf, 0, total, Charsets.UTF_8)
            }
        }
    }

    fun scheduleAutoSyncIfEnabled(context: Context, delaySeconds: Long = 5L) {
        val app = context.applicationContext
        val storage = runCatching { BluewinkStorage.getInstance(app) }.getOrNull() ?: return
        val cfg = storage.loadCloudSyncConfig()
        if (!cfg.autoSyncEnabled || cfg.driveFileUri.isBlank()) return

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<CloudDriveSyncWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setConstraints(constraints)
            .build()
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork(
                WORK_CLOUD_SYNC,
                ExistingWorkPolicy.REPLACE,
                req,
            )
        }
    }

    fun cancelPendingSync(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_CLOUD_SYNC)
        }
    }
}

class CloudDriveSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val result = CloudDriveSyncManager.syncToLinkedDriveFile(applicationContext)
        return if (result.isSuccess) {
            Result.success()
        } else {
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }
}

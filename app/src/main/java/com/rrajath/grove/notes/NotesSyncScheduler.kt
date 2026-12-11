package com.rrajath.grove.notes

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rrajath.grove.GroveApplication
import com.flareins.app.lan.LanError
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Optional hourly resume against the last paired notes-sync desktop. */
class NotesSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? GroveApplication ?: return Result.failure()
        if (!app.notesSyncSettings.lanBackgroundSyncEnabled) return Result.success()
        return try {
            app.notesSync.resumeLastSession()
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (_: LanError.InitialSyncConfirmationRequired) {
            // Needs a foreground confirmation; retrying in the background cannot help.
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

object NotesSyncScheduler {
    const val PERIODIC_NAME = "flareins-notes-lan-sync"

    fun configure(context: Context, enabled: Boolean, updateExisting: Boolean = false) {
        val work = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            work.cancelUniqueWork(PERIODIC_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<NotesSyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        work.enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            if (updateExisting) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}

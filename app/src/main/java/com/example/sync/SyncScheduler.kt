package com.example.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.local.RepositoryEntity
import java.util.concurrent.TimeUnit

object SyncScheduler {
    private const val PERIODIC_PREFIX = "gitnconnect_periodic_"
    private const val IMMEDIATE_ALL_WORK = "gitnconnect_sync_all_now"

    fun scheduleRepoPeriodicSync(context: Context, repo: RepositoryEntity) {
        val wm = WorkManager.getInstance(context.applicationContext)
        val workName = "$PERIODIC_PREFIX${repo.id}"
        if (!repo.autoSyncEnabled) {
            wm.cancelUniqueWork(workName)
            return
        }

        val intervalMinutes = repo.syncIntervalMinutes.coerceAtLeast(15).toLong()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (repo.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
            )
            .build()

        val request = PeriodicWorkRequestBuilder<RepoSyncWorker>(intervalMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setInputData(Data.Builder().putString(RepoSyncWorker.KEY_REPO_ID, repo.id).build())
            .build()

        wm.enqueueUniquePeriodicWork(
            workName,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun cancelRepoPeriodicSync(context: Context, repoId: String) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork("$PERIODIC_PREFIX$repoId")
    }

    fun triggerImmediateSyncAll(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        val request = OneTimeWorkRequestBuilder<RepoSyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()

        wm.enqueueUniqueWork(
            IMMEDIATE_ALL_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }
}

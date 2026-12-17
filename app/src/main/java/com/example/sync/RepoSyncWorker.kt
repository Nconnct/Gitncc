package com.example.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.R
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.RepositoryEntity
import com.example.data.local.SecretVault
import com.example.data.local.SyncLogEntity
import com.example.data.local.SyncStatus
import com.example.git.GitEngine
import kotlinx.coroutines.flow.first
import java.io.File

class RepoSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val db = AppDatabase.getInstance(applicationContext)
        val repoDao = db.repositoryDao()
        val syncLogDao = db.syncLogDao()
        val vault = SecretVault(applicationContext)
        val prefs = AppPreferences(applicationContext)
        val gitEngine = GitEngine()

        val targetRepoId = inputData.getString(KEY_REPO_ID)
        val repos: List<RepositoryEntity> = if (!targetRepoId.isNullOrBlank()) {
            listOfNotNull(repoDao.getById(targetRepoId))
        } else {
            repoDao.getAutoSyncRepos().ifEmpty { repoDao.getAllOnce() }
        }

        if (repos.isEmpty()) return Result.success()

        var anyFailure = false
        var syncedCount = 0

        for (repo in repos) {
            val dir = File(repo.localPath)
            if (!dir.exists() || !File(dir, ".git").exists()) {
                val msg = "Repository directory missing on device"
                repoDao.update(
                    repo.copy(
                        lastSyncStatus = SyncStatus.ERROR.name,
                        lastSyncMessage = msg,
                    ),
                )
                syncLogDao.insert(
                    SyncLogEntity(
                        repoId = repo.id,
                        repoName = repo.name,
                        operation = "SYNC",
                        status = SyncStatus.ERROR.name,
                        message = msg,
                    ),
                )
                anyFailure = true
                continue
            }

            repoDao.update(repo.copy(lastSyncStatus = SyncStatus.SYNCING.name))
            val token = vault.getSecret(repo.credentialRef)
            val result = runCatching {
                gitEngine.sync(dir, repo.username, token)
            }.getOrElse { err ->
                com.example.git.GitSyncResult(
                    success = false,
                    message = err.message ?: "Sync failed",
                    currentBranch = repo.currentBranch,
                )
            }

            val finalStatus = when {
                result.hasConflicts -> SyncStatus.CONFLICT
                result.success -> SyncStatus.SUCCESS
                else -> SyncStatus.ERROR
            }
            if (!result.success) anyFailure = true else syncedCount++

            repoDao.update(
                repo.copy(
                    currentBranch = result.currentBranch,
                    lastSyncStatus = finalStatus.name,
                    lastSyncMessage = result.message,
                    lastSyncedAt = System.currentTimeMillis(),
                ),
            )
            syncLogDao.insert(
                SyncLogEntity(
                    repoId = repo.id,
                    repoName = repo.name,
                    operation = "SYNC",
                    status = finalStatus.name,
                    message = result.message,
                    filesChanged = result.filesChanged,
                ),
            )
        }

        val settings = prefs.settings.first()
        if (settings.syncNotificationsEnabled) {
            postSyncNotification(
                context = applicationContext,
                title = if (anyFailure) "GitNconnect sync completed with warnings" else "GitNconnect sync complete",
                body = "$syncedCount of ${repos.size} repository(s) synced cleanly.",
            )
        }

        return if (anyFailure && runAttemptCount < 2) Result.retry() else Result.success()
    }

    private fun postSyncNotification(context: Context, title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Repository Sync",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Background Git repository sync results"
            }
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sync_tile)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_REPO_ID = "repo_id"
        private const val CHANNEL_ID = "gitnconnect_sync_channel"
        private const val NOTIFICATION_ID = 4102
    }
}

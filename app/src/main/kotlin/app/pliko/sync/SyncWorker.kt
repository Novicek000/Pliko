package app.pliko.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.pliko.PlikoApplication
import app.pliko.core.sync.SyncEngine
import app.pliko.core.sync.SyncJob
import java.util.concurrent.TimeUnit

/** Runs one sync job (periodically or on demand). */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString("job") ?: return Result.failure()
        val container = (applicationContext as PlikoApplication).container
        val job = container.syncJobs.items.value.firstOrNull { it.id == id } ?: return Result.failure()
        return if (SyncRunner.run(applicationContext, job)) Result.success() else Result.retry()
    }
}

object SyncRunner {
    private val running = java.util.concurrent.atomic.AtomicInteger()
    val busy: Boolean get() = running.get() > 0

    /** Runs [job] now and stores the result; returns false on a connection-level failure. */
    suspend fun run(context: Context, job: SyncJob, onProgress: (String) -> Unit = {}): Boolean {
        val container = (context.applicationContext as PlikoApplication).container
        val remote = container.sources.get(job.remoteSourceId)
        if (remote == null) {
            container.syncJobs.save(job.copy(lastRun = System.currentTimeMillis(), lastResult = "error:source"))
            return true
        }
        running.incrementAndGet()
        return try {
            val res = SyncEngine().sync(
                container.localSource, job.localPath, remote, job.remotePath, job.mode,
                container.syncJobs.snapshot(job.id), job.deleteExtras, onProgress,
            )
            container.syncJobs.saveSnapshot(job.id, res.snapshot)
            val s = res.stats
            val summary = "ok:${s.uploaded}:${s.downloaded}:${s.deletedLocal + s.deletedRemote}:${s.conflicts}:${s.errors.size}"
            container.syncJobs.save(job.copy(lastRun = System.currentTimeMillis(), lastResult = summary))
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            container.syncJobs.save(job.copy(lastRun = System.currentTimeMillis(), lastResult = "error:" + (e.message ?: "")))
            false
        } finally {
            running.decrementAndGet()
        }
    }
}

object SyncScheduler {
    private fun name(id: String) = "sync-$id"

    fun reschedule(context: Context, jobs: List<SyncJob>) {
        val wm = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
        val onlyCharging = (context.applicationContext as? PlikoApplication)?.container?.settings?.current?.syncOnlyCharging ?: true
        for (job in jobs) {
            if (!job.enabled || job.intervalMinutes <= 0) {
                wm.cancelUniqueWork(name(job.id))
                continue
            }
            val req = PeriodicWorkRequestBuilder<SyncWorker>(job.intervalMinutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (job.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .setRequiresCharging(onlyCharging)
                        .build(),
                )
                .setInputData(workDataOf("job" to job.id))
                .build()
            wm.enqueueUniquePeriodicWork(name(job.id), ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }

    fun cancel(context: Context, id: String) {
        WorkManager.getInstance(context).cancelUniqueWork(name(id))
    }

    fun runNow(context: Context, id: String) {
        val req = OneTimeWorkRequestBuilder<SyncWorker>().setInputData(workDataOf("job" to id)).build()
        WorkManager.getInstance(context).enqueueUniqueWork("sync-now-$id", ExistingWorkPolicy.KEEP, req)
    }
}

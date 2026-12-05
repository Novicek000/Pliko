package app.pliko.cache

import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.pliko.core.cache.CacheCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Deletes old temporary files once a day, only while the phone is idle and the battery is fine. */
class CacheCleanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching { AppCache.clean(applicationContext) }
        runCatching { (applicationContext as app.pliko.PlikoApplication).container.trash.purgeExpired() }
        Result.success()
    }
}

object AppCache {
    fun dirs(context: Context): List<File> = listOfNotNull(context.cacheDir, context.externalCacheDir)

    fun size(context: Context): Long = CacheCleaner.size(dirs(context))

    /** The scheduled clean-up: old files only. */
    fun clean(context: Context): CacheCleaner.Result = CacheCleaner().clean(dirs(context))

    /** "Clear cache" in Settings: everything, including thumbnails, except files in use right now. */
    fun clearAll(context: Context): CacheCleaner.Result =
        CacheCleaner(skip = emptySet(), maxAgeMs = 0, maxAgeFor = emptyMap(), maxTotalBytes = 0, protectNewerThanMs = 5 * 60 * 1000L)
            .clean(dirs(context))

    private const val WORK = "cache-clean"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .apply { if (Build.VERSION.SDK_INT >= 23) setRequiresDeviceIdle(true) }
            .build()
        val request = PeriodicWorkRequestBuilder<CacheCleanWorker>(1, TimeUnit.DAYS, 6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

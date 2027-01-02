package app.pliko.update

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.pliko.AppContainer
import app.pliko.BuildConfig
import app.pliko.PlikoApplication
import app.pliko.core.session.IdleReset
import app.pliko.data.Settings
import app.pliko.data.UpdateResult
import app.pliko.media.MusicPlayer
import app.pliko.sync.SyncRunner
import app.pliko.transfer.Transfers
import app.pliko.transfer.TrashEmptyService
import app.pliko.util.AppVisibility
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Updates Pliko in the background, without any question: Shizuku runs "pm install" with the rights of the shell.
 * Installing kills the app, so it waits until Pliko has nothing to do; [UpdatedReceiver] then tells the user.
 * While Shizuku isn't running, or after a failed installation, the usual update screen asks instead.
 */
object SilentUpdate {
    enum class Outcome { OFF, NO_SHIZUKU, UP_TO_DATE, BUSY, OFFLINE, FAILED, INSTALLED }

    private const val TAG = "PlikoUpdate"
    private const val WORK = "silent-update"
    /** How long the background update may be late before the app asks by itself (no Wi-Fi, Pliko always busy...). */
    private const val GRACE_HOURS = 72

    /** The oldest version code worth installing (tests reinstall the same version). */
    internal var minVersionCode = BuildConfig.VERSION_CODE + 1L
    /** Tests can't wait an hour. */
    internal var idleMs = IdleReset.IDLE_MS

    fun schedule(context: Context, settings: Settings) {
        val wm = WorkManager.getInstance(context)
        if (!settings.silentUpdates || !settings.autoCheckUpdates) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<Worker>(settings.updateIntervalHours.toLong(), TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result = when (run(applicationContext)) {
            Outcome.BUSY, Outcome.OFFLINE -> Result.retry()
            else -> Result.success()
        }
    }

    /** Extra hours the check at app start waits, leaving the update to the background. 0 when that can't work now. */
    suspend fun graceHours(container: AppContainer, settings: Settings): Int = when {
        !settings.silentUpdates -> 0
        withContext(Dispatchers.IO) { container.updates.failedTag } != null -> 0
        container.shizuku.awaitReady(2_000) -> GRACE_HOURS
        else -> 0
    }

    /**
     * Whether the installation would interrupt something. An open but hidden screen counts for an hour: after that
     * Pliko starts again from the home screen anyway.
     */
    fun busy(container: AppContainer): Boolean {
        if (AppVisibility.visible || Transfers.busy || TrashEmptyService.running || SyncRunner.busy) return true
        if (MusicPlayer.active.value || container.volumeJobs.busy.value != null || container.localServers.state.value.anyRunning) return true
        val left = AppVisibility.hiddenAt
        return left != 0L && !IdleReset.shouldReset(left, Transfers.lastEndedAt, SystemClock.elapsedRealtime(), false, idleMs)
    }

    /**
     * Checks, downloads and installs. Ends with the process when it works: [Outcome.INSTALLED] is hardly ever returned.
     * [install] writes the APK to the package manager and returns its answer ([viaShizuku]; null: no Shizuku).
     */
    suspend fun run(context: Context, install: ((File) -> String?)? = null): Outcome = withContext(Dispatchers.IO) {
        val container = (context.applicationContext as PlikoApplication).container
        val updates = container.updates
        val settings = container.settings.flow.first()
        if (!settings.silentUpdates || !settings.autoCheckUpdates) return@withContext Outcome.OFF
        if (install == null && !container.shizuku.awaitReady(15_000)) return@withContext done(Outcome.NO_SHIZUKU)
        val release = when (val result = updates.check()) {
            is UpdateResult.Error -> return@withContext done(Outcome.OFFLINE, result.message)
            UpdateResult.UpToDate -> {
                updates.markAutoChecked()
                return@withContext done(Outcome.UP_TO_DATE)
            }
            is UpdateResult.Available -> result.release
        }
        val asset = release.apk
        if (asset == null || updates.failedTag == release.tag) return@withContext done(Outcome.FAILED, release.tag)
        if (busy(container)) return@withContext done(Outcome.BUSY)
        val apk = try {
            updates.download(asset) {}
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext done(Outcome.OFFLINE, e.toString())
        }
        problem(context, apk, asset.size)?.let {
            apk.delete()
            updates.failedTag = release.tag
            return@withContext done(Outcome.FAILED, it)
        }
        // The download took a while.
        if (busy(container)) return@withContext done(Outcome.BUSY)
        withContext(NonCancellable) {
            updates.installing = release.tag
            val answer = runCatching { if (install != null) install(apk) else viaShizuku(container, apk) }
                .getOrElse { "-1\n$it" }
            if (answer != null && answer.startsWith("0\n")) {
                done(Outcome.INSTALLED)
            } else {
                updates.installing = null
                // No answer: Shizuku stopped meanwhile, the next run tries again.
                if (answer == null) done(Outcome.NO_SHIZUKU) else {
                    updates.failedTag = release.tag
                    done(Outcome.FAILED, answer)
                }
            }
        }
    }

    private fun done(outcome: Outcome, detail: String = ""): Outcome {
        Log.i(TAG, "$outcome $detail")
        return outcome
    }

    /** The shell could install any app at all, so only a complete, newer Pliko gets through. Android itself compares the signatures. */
    private fun problem(context: Context, apk: File, size: Long): String? {
        if (size > 0 && apk.length() != size) return "size ${apk.length()} instead of $size"
        val info = context.packageManager.getPackageArchiveInfo(apk.path, 0) ?: return "not an APK"
        if (info.packageName != context.packageName) return "package ${info.packageName}"
        val code = PackageInfoCompat.getLongVersionCode(info)
        return if (code < minVersionCode) "version code $code" else null
    }

    private fun viaShizuku(container: AppContainer, apk: File): String? {
        val service = container.shizuku.service() ?: return null
        val pipe = service.openInstall(apk.length(), Process.myUid() / 100_000) ?: return null
        feed(apk, pipe)
        return service.installResult()
    }

    /** A refused installation closes the pipe early; its answer says why. */
    internal fun feed(apk: File, pipe: ParcelFileDescriptor) {
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(pipe).use { out -> apk.inputStream().use { it.copyTo(out, 128 * 1024) } }
        } catch (e: java.io.IOException) {
            Log.w(TAG, "pipe closed", e)
        }
    }
}

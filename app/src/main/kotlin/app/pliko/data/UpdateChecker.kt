package app.pliko.data

import android.content.Context
import app.pliko.BuildConfig
import app.pliko.core.update.Versions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

@Serializable
data class GithubAsset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
    val size: Long = 0,
)

@Serializable
data class GithubRelease(
    @SerialName("tag_name") val tag: String,
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GithubAsset> = emptyList(),
) {
    /**
     * The APK to install: Pliko-X.apk. Since 2.6 one APK serves phones and TVs; releases still carry a copy
     * named Pliko-TV-X.apk, which the separate TV app of 2.5.x (app.pliko.tv) looks for.
     */
    val apk: GithubAsset? get() = apkFor(false) ?: apkFor(true)

    fun apkFor(tv: Boolean): GithubAsset? = assets.firstOrNull {
        it.name.endsWith(".apk", ignoreCase = true) && isTvAsset(it.name) == tv
    }

    companion object {
        fun isTvAsset(name: String) = name.contains("-tv", ignoreCase = true) || name.contains("_tv", ignoreCase = true)
    }
}

sealed interface UpdateResult {
    data object UpToDate : UpdateResult
    /** [release] is the newest one; [notes] holds every release newer than the installed version, newest first. */
    data class Available(val release: GithubRelease, val notes: List<GithubRelease> = listOf(release)) : UpdateResult
    data class Error(val message: String) : UpdateResult
}

/** Checks GitHub Releases of the Pliko repository and downloads the APK. */
class UpdateChecker(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    val currentVersion: String = BuildConfig.VERSION_NAME
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    /** Automatic checks run at most once per [intervalHours] (set in Settings, weekly by default); a manual check is always allowed. */
    fun autoCheckDue(now: Long = System.currentTimeMillis(), intervalHours: Int = DEFAULT_INTERVAL_HOURS): Boolean {
        val last = prefs.getLong(KEY_LAST_AUTO, 0L)
        return last == 0L || now < last || now - last >= intervalHours.coerceAtLeast(1) * HOUR_MS
    }

    /** Called only after the server answered, so a check without network is retried at the next start. */
    fun markAutoChecked(now: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_LAST_AUTO, now).apply()
    }

    companion object {
        private const val KEY_LAST_AUTO = "last_auto_check"
        private const val HOUR_MS = 60L * 60 * 1000
        /** Choices of the Settings slider, in hours: 12 h, 1, 2, 5, 7 and 14 days. */
        val INTERVAL_HOURS = listOf(12, 24, 48, 120, 168, 336)
        const val DEFAULT_INTERVAL_HOURS = 168
    }

    suspend fun check(): UpdateResult = withContext(Dispatchers.IO) {
        try {
            val url = URL("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases?per_page=20")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Pliko-Android")
            }
            try {
                when (conn.responseCode) {
                    200 -> {
                        val all = json.decodeFromString<List<GithubRelease>>(conn.inputStream.bufferedReader().use { it.readText() })
                        val newer = all
                            .filter { !it.draft && !it.prerelease && Versions.isNewer(it.tag, currentVersion) }
                            .sortedWith { a, b -> Versions.compare(b.tag.removePrefix("v"), a.tag.removePrefix("v")) }
                        val latest = newer.firstOrNull { it.apk != null } ?: newer.firstOrNull()
                        if (latest == null) UpdateResult.UpToDate else UpdateResult.Available(latest, newer)
                    }
                    404 -> UpdateResult.UpToDate
                    else -> UpdateResult.Error("HTTP ${conn.responseCode}")
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            UpdateResult.Error(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Downloads the APK; [onProgress] gets 0..1 about ten times a second. */
    suspend fun download(asset: GithubAsset, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "Pliko-update.apk")
        var url = URL(asset.downloadUrl)
        var conn: HttpURLConnection
        var redirects = 0
        while (true) {
            conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Pliko-Android")
            }
            val code = conn.responseCode
            if (code in 300..399 && redirects < 5) {
                url = URL(url, conn.getHeaderField("Location"))
                conn.disconnect()
                redirects++
                continue
            }
            if (code != 200) throw IllegalStateException("HTTP $code")
            break
        }
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: asset.size
        conn.inputStream.use { input ->
            target.outputStream().use { out ->
                val buf = ByteArray(128 * 1024)
                var done = 0L
                var lastReport = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (total > 0 && now - lastReport >= 100) {
                        lastReport = now
                        onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        conn.disconnect()
        onProgress(1f)
        target
    }
}

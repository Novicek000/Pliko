package app.pliko.util

import android.app.Activity
import android.app.Application
import android.os.Bundle

/** Whether any Pliko screen is visible (counts started activities). */
object AppVisibility : Application.ActivityLifecycleCallbacks {
    @Volatile private var started = 0
    val visible: Boolean get() = started > 0
    /** elapsedRealtime when the last screen was hidden; 0 when none was shown since the process started. */
    @Volatile var hiddenAt = 0L
        private set

    fun install(app: Application) = app.registerActivityLifecycleCallbacks(this)

    override fun onActivityStarted(activity: Activity) { started++ }
    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) hiddenAt = android.os.SystemClock.elapsedRealtime()
    }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}

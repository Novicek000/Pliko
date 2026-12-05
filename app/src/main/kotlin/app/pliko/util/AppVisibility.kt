package app.pliko.util

import android.app.Activity
import android.app.Application
import android.os.Bundle

/** Whether any Pliko screen is visible (counts started activities). */
object AppVisibility : Application.ActivityLifecycleCallbacks {
    @Volatile private var started = 0
    val visible: Boolean get() = started > 0

    fun install(app: Application) = app.registerActivityLifecycleCallbacks(this)

    override fun onActivityStarted(activity: Activity) { started++ }
    override fun onActivityStopped(activity: Activity) { started = (started - 1).coerceAtLeast(0) }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}

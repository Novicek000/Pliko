package app.pliko.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** Toast that is always shown on the main thread, whatever thread or dispatcher calls it. */
object MainToast {
    private val main = Handler(Looper.getMainLooper())

    class Pending(private val show: () -> Unit) {
        fun show() {
            if (Looper.myLooper() == Looper.getMainLooper()) show.invoke() else main.post(show)
        }
    }

    fun makeText(context: Context, resId: Int, duration: Int) = Pending { Toast.makeText(context, resId, duration).show() }
    fun makeText(context: Context, text: CharSequence, duration: Int) = Pending { Toast.makeText(context, text, duration).show() }
}

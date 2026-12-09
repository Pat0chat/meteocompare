package com.meteocompare.app.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Explicit immutable PendingIntents; never exported. Swipe dismissal is an opt-out. */
class PersistentWeatherReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.data?.lastPathSegment ?: return
        val action = intent.action
        if (action != DISMISS && action != REFRESH) return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_000L) {
                    if (action == DISMISS) {
                        PersistentWeatherStore(app).update { it.withCity(key, false) }
                        PersistentWeatherScheduler.reconcile(app)?.await()
                    } else PersistentWeatherScheduler.refresh(app, key, force = true)?.await()
                }
            } catch (error: Exception) {
                Log.w("MeteoCompare/Notif", "Persistent weather action failed", error)
            } finally {
                pending.finish()
            }
        }
    }
    companion object {
        const val DISMISS = "com.meteocompare.app.PERSISTENT_WEATHER_DISMISS"
        const val REFRESH = "com.meteocompare.app.PERSISTENT_WEATHER_REFRESH"
        const val OPEN = "com.meteocompare.app.PERSISTENT_WEATHER_OPEN"
    }
}

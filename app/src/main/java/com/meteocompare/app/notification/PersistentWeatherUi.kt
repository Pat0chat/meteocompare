package com.meteocompare.app.notification

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.meteocompare.app.ui.components.AppToastEvent
import com.meteocompare.app.ui.components.AppToastType
import com.meteocompare.app.ui.components.rememberAppToastDispatcher
import com.meteocompare.app.core.util.runSuspendCatching
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocompare.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PersistentWeatherActions(
    val settings: PersistentWeatherSettings,
    val toggleCity: (String, Boolean) -> Unit,
    val toggleEnabled: (Boolean) -> Unit,
    val updateOptions: ((PersistentWeatherSettings) -> PersistentWeatherSettings) -> Unit,
    val openSettings: () -> Unit = {}
)

@Composable
internal fun rememberPersistentWeatherActions(): PersistentWeatherActions {
    val context = LocalContext.current
    val app = context.applicationContext
    val store = remember(app) { PersistentWeatherStore(app) }
    val flow = remember(store) { store.observe() }
    val settings by flow.collectAsStateWithLifecycle(initialValue = PersistentWeatherSettings())
    val scope = rememberCoroutineScope()
    val showToast = rememberAppToastDispatcher()
    var pendingKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMaster by rememberSaveable { mutableStateOf(false) }
    fun apply(transform: (PersistentWeatherSettings) -> PersistentWeatherSettings, requiresPermission: Boolean = false) {
        scope.launch {
            val result = runSuspendCatching { withContext(Dispatchers.IO) {
                if (requiresPermission && !PersistentWeatherNotifier(app).canPost()) false else {
                    val previous = store.read()
                    val next = store.update(transform)
                    // Ensure the first activation renders even if the application observer has
                    // not yet received its initial settings. Both paths use unique KEEP work.
                    // Further changes are handled by the observer (replacement when needed).
                    val firstActivation = previous.activeIds.isEmpty() && next.activeIds.isNotEmpty()
                    PersistentWeatherScheduler.reconcile(app, kick = firstActivation)
                    true
                }
            } }
            if (result.isFailure) showToast(AppToastEvent.warning(R.string.toast_notifications_schedule_warning))
            else if (result.getOrNull() == false) showToast(AppToastEvent(
                messageRes = R.string.settings_notifications_blocked, type = AppToastType.WARNING,
                actionLabelRes = R.string.settings_notifications_open_system, onAction = { openPersistentSystemSettings(context) }
            ))
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val key = pendingKey
        val master = pendingMaster
        pendingKey = null
        pendingMaster = false
        if (granted && master) apply({ it.copy(enabled = true) }, true)
        else if (granted && key != null) apply({ it.withCity(key, true) }, true)
        else if (!granted) showToast(AppToastEvent(
            messageRes = R.string.toast_notifications_permission_denied, type = AppToastType.WARNING,
            actionLabelRes = R.string.settings_notifications_open_system, onAction = { openPersistentSystemSettings(context) }
        ))
    }
    return PersistentWeatherActions(settings, { id, selected ->
        val key = persistentCityKey(id)
        if (selected && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingMaster = false
            pendingKey = key
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else apply({ it.withCity(key, selected) }, selected)
    }, { enabled ->
        if (enabled && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingKey = null
            pendingMaster = true
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else apply({ it.copy(enabled = enabled) }, enabled)
    }, { transform -> apply(transform) }, { openPersistentSystemSettings(context) })
}

private fun openPersistentSystemSettings(context: Context) {
    val channelExists = context.getSystemService(NotificationManager::class.java)
        .getNotificationChannel(PersistentWeatherNotifier.CHANNEL) != null
    val intent = if (channelExists) Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_CHANNEL_ID, PersistentWeatherNotifier.CHANNEL)
    else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    runCatching { context.startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
}

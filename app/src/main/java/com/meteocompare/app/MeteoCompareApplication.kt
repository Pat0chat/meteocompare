package com.meteocompare.app

import android.app.Application
import android.appwidget.AppWidgetManager
import android.os.StrictMode
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.meteocompare.app.core.locale.initializePersistedLocaleCache
import com.meteocompare.app.core.util.runSuspendCatching
import com.meteocompare.app.data.worker.BiasRefreshScheduler
import com.meteocompare.app.data.worker.StorageMaintenanceScheduler
import com.meteocompare.app.notification.WeatherNotificationEntryPoint
import com.meteocompare.app.notification.PersistentWeatherScheduler
import com.meteocompare.app.notification.WeatherNotificationScheduler
import com.meteocompare.app.widget.WidgetReceivers
import com.meteocompare.app.widget.WidgetRefreshScheduler
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Application Hilt racine.
 *
 * ## Rôle
 *
 * Bootstrap de Hilt via [HiltAndroidApp] + planification des workers
 * périodiques globaux — indépendants d'une UI particulière.
 *
 * ## Workers planifiés ici
 *
 * - [WeatherNotificationScheduler] — notifications météo locales (résumé
 *   quotidien, alertes), uniquement si l'utilisateur en a activé.
 * - [BiasRefreshScheduler] — fetch delta quotidien des références historiques pour le
 *   feature "suivi de biais" (chip sous les noms de modèle dans CityDetail).
 *   Les démarrages ordinaires utilisent `ExistingPeriodicWorkPolicy.KEEP` :
 *   le travail existant est conservé sans annulation/replanification.
 *
 * ## Réparation de la planification widget
 *
 * À chaque démarrage de process, l'application vérifie si au moins une
 * instance de widget est posée. Si oui, elle garantit la présence du travail
 * unique avec la policy KEEP. La migration de sa spécification via UPDATE est
 * réservée au broadcast MY_PACKAGE_REPLACED.
 */
@HiltAndroidApp
class MeteoCompareApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        // Lecture disque unique de la source canonique de locale, effectuée
        // avant StrictMode. MainActivity et les widgets utilisent ensuite le
        // cache mémoire sans relire SharedPreferences sur le thread principal.
        initializePersistedLocaleCache(this)

        // Détecte en développement les I/O réseau/disque sur Main et les
        // ressources Android qui resteraient enregistrées après leur cycle de
        // vie. Aucun coût ni changement de politique dans les builds release.
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectActivityLeaks()
                    .detectLeakedClosableObjects()
                    .detectLeakedRegistrationObjects()
                    .penaltyLog()
                    .build()
            )

            // Diagnostic matériel, pas une preuve de packaging : un émulateur
            // 4 KiB ne peut PAS valider la compatibilité APK/AAB 16 KiB.
            // Les vérifications ELF/ZIP/AAB sont faites par le gate de release.
            val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }
                .getOrElse { -1L }
            val state = when (pageSize) {
                16_384L -> "RUNTIME_16K: appareil avec pages 16 KiB (tester le chargement des écrans natifs)"
                4_096L -> "RUNTIME_4K: ce démarrage ne valide PAS les pages 16 KiB"
                else -> "RUNTIME_UNKNOWN: taille de page inattendue"
            }
            Log.i("MeteoCompare/16KiB", "pageSizeBytes=$pageSize $state")
        }

        // Les macrobenchmarks COLD arrêtent le processus entre les itérations.
        // Aucun travail automatique ne doit pouvoir le réveiller avant la
        // mesure suivante. Le profil de démarrage, Hilt, la locale et le reste
        // de l'application restent initialisés normalement. Ce garde concerne
        // exclusivement l'APK benchmark, jamais debug ou release.
        if (BuildConfig.BUILD_TYPE == "benchmark") return

        // Les gardes de fraîcheur utilisent SharedPreferences et WorkManager
        // peut consulter sa base interne. Ces opérations ne participent pas au
        // premier rendu : les exécuter sur IO évite toute lecture disque sur
        // Main et réduit la contention pendant la première frame Compose.
        PersistentWeatherScheduler.observeChanges(this, applicationScope)
        applicationScope.launch {
            runCatching {
                BiasRefreshScheduler.schedule(this@MeteoCompareApplication)
            }.onFailure { error ->
                Log.w("MeteoCompare/BiasWorker", "Unable to schedule bias refresh", error)
            }

            runCatching { StorageMaintenanceScheduler.schedule(this@MeteoCompareApplication) }
                .onFailure { Log.w("MeteoCompare/Storage", "Unable to schedule storage maintenance", it) }

            // Notifications météo : garantit la présence des travaux attendus
            // (KEEP) sans décaler une planification valide. Rien n'est planifié
            // tant que l'utilisateur n'a activé aucune notification.
            runSuspendCatching {
                val entry = EntryPointAccessors
                    .fromApplication(this@MeteoCompareApplication, WeatherNotificationEntryPoint::class.java)
                val prefs = entry.userPreferencesRepository()
                val storedSettings = prefs.observeNotificationSettings().first()
                val favoriteIds = entry.cityRepository().observeFavorites().first().mapTo(mutableSetOf()) { it.id }
                val cleanedSettings = storedSettings.retainingCities(favoriteIds)
                val settings = if (cleanedSettings != storedSettings) {
                    prefs.updateNotificationSettings { current -> current.retainingCities(favoriteIds) }
                } else {
                    storedSettings
                }
                WeatherNotificationScheduler.ensureScheduled(this@MeteoCompareApplication, settings)
            }.onFailure { error ->
                Log.w("MeteoCompare/Notif", "Unable to schedule weather notifications", error)
            }

            // Garantit la présence du travail sans remplacer une planification
            // déjà valide. La policy UPDATE est réservée à MY_PACKAGE_REPLACED.
            // On ne programme rien quand aucun widget n'est réellement posé.
            val hasWidgets = runCatching {
                WidgetReceivers.anyAlive(
                    this@MeteoCompareApplication,
                    AppWidgetManager.getInstance(this@MeteoCompareApplication)
                )
            }.getOrElse { error ->
                // Un launcher constructeur ne doit jamais pouvoir faire échouer le
                // démarrage complet de l'application. Le prochain onUpdate du
                // provider ou la prochaine ouverture réparera la planification.
                Log.w("MeteoCompare/Widget", "Unable to inspect installed widgets", error)
                false
            }
            if (hasWidgets) {
                runCatching {
                    WidgetRefreshScheduler.schedule(this@MeteoCompareApplication)
                }.onFailure { error ->
                    Log.w("MeteoCompare/Widget", "Unable to schedule widget refresh", error)
                }
            }
        }
    }
}

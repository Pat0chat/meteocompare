package com.meteocompare.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocompare.app.BuildConfig
import com.meteocompare.app.R
import com.meteocompare.app.core.locale.applyPersistedLocale
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.ThemePreference
import com.meteocompare.app.domain.repository.UserPreferencesRepository
import javax.inject.Inject
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Activité de configuration ouverte automatiquement par le système quand
 * l'utilisateur pose le widget sur son écran d'accueil (ou choisit
 * "Reconfigurer" sur long-press, Android 12+).
 *
 * Contrat système :
 *   - L'intent contient EXTRA_APPWIDGET_ID (id du widget qu'on configure).
 *   - On DOIT setResult(RESULT_OK, intent avec APPWIDGET_ID) pour valider,
 *     ou setResult(RESULT_CANCELED) pour annuler (le système supprime alors
 *     le widget automatiquement). Le résultat par défaut d'une Activity est
 *     RESULT_CANCELED — on le met explicitement pour être clair.
 *
 * Choix UX :
 *   - Liste des villes favorites (RadioButton) : simple, familier, marche avec
 *     TalkBack. Une DropdownMenu serait plus compacte mais gênerait la
 *     découvrabilité — l'utilisateur voit toutes ses villes d'un coup.
 *   - Slider d'opacité 0-100 : granularité fine plutôt que 5 presets, l'user
 *     ajuste finement au wallpaper qu'il a. Valeur affichée en % à droite pour
 *     éviter le sentiment "combien est-ce que je viens de mettre exactement ?".
 *
 * Hilt : @AndroidEntryPoint pour l'injection du CityRepository via l'EntryPoint.
 * LaunchedEffect charge les favoris et les préférences du widget avant le
 * formulaire ; rememberSaveable conserve les choix en cours après rotation.
 */
@AndroidEntryPoint
class MeteoWidgetConfigActivity : ComponentActivity() {
    @Inject lateinit var userPreferences: UserPreferencesRepository

    /**
     * Applique la locale persistée AVANT que les ressources soient résolues.
     *
     * Sans ce override, l'écran de config du widget affichait toujours en
     * langue système (souvent anglais US pour les devs), même quand l'app
     * était configurée en français. La bascule ici passe par le même
     * helper que MainActivity — voir [applyPersistedLocale] pour la
     * justification de l'approche SharedPreferences maison.
     */
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(applyPersistedLocale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Toujours partir de RESULT_CANCELED. Une Activity exportée ne doit
        // jamais valider un widget tant que l'identité du provider n'a pas été
        // vérifiée contre notre registre interne.
        setResult(Activity.RESULT_CANCELED)

        val widgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val providerClassName = resolveOwnedProviderClassName(widgetId)
        if (providerClassName == null) {
            // L'id doit appartenir à un AppWidgetProvider MeteoCompare déclaré
            // dans WidgetReceivers.All. Cela bloque les lancements externes
            // forgés avec un id arbitraire ou le provider d'une autre app.
            finish()
            return
        }

        val themePreferences = userPreferences.observeThemePreference()
        setContent {
            val themePreference by themePreferences.collectAsStateWithLifecycle(initialValue = ThemePreference.SYSTEM)
            MeteoCompareTheme(themePreference = themePreference) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground
                ) {
                    WidgetConfigScreen(
                        widgetId = widgetId,
                        insightMode = isInsightWidgetProvider(providerClassName),
                        onSave = { cityId, opacityPct, forecastMode, bgColorArgb, textColorArgb,
                                   cornerStyle, cornerRadiusDp, contentSpacing, showCurrentConditions, textSizePct, autoTextSize, showLocationRefresh ->
                            persistAndFinish(
                                widgetId = widgetId,
                                expectedProviderClassName = providerClassName,
                                cityId = cityId,
                                opacityPct = opacityPct,
                                forecastMode = forecastMode,
                                bgColorArgb = bgColorArgb,
                                textColorArgb = textColorArgb,
                                cornerStyle = cornerStyle,
                                cornerRadiusDp = cornerRadiusDp,
                                contentSpacing = contentSpacing,
                                showCurrentConditions = showCurrentConditions,
                                textSizePct = textSizePct,
                                autoTextSize = autoTextSize,
                                showLocationRefresh = showLocationRefresh
                            )
                        },
                        onCancel = { finish() }
                    )
                }
            }
        }
    }

    /**
     * Résout le provider réel du widget et vérifie qu'il appartient bien à
     * MeteoCompare et au registre des receivers autorisés.
     *
     * Le fallback d'instrumentation n'existe que dans les builds DEBUG afin
     * que les tests UI puissent rendre l'écran sans launcher/AppWidgetHost. Il
     * est totalement absent du chemin de décision d'une release.
     */
    private fun resolveOwnedProviderClassName(widgetId: Int): String? {
        val provider = runCatching {
            AppWidgetManager.getInstance(this)
                .getAppWidgetInfo(widgetId)
                ?.provider
        }.getOrNull()

        val realProviderClass = provider?.className?.takeIf { className ->
            isOwnedWidgetProvider(
                appPackageName = packageName,
                providerPackageName = provider.packageName,
                providerClassName = className
            )
        }
        if (realProviderClass != null) return realProviderClass

        if (!BuildConfig.DEBUG) return null
        return intent?.getStringExtra(EXTRA_DEBUG_PROVIDER_CLASS_NAME)
            ?.takeIf(::isRegisteredWidgetProviderClassName)
    }

    /**
     * Un seul rendu ciblé par sauvegarde. L'ancien chemin combinait
     * update() ET APPWIDGET_UPDATE, qui lançait ensuite un worker forcé
     * pour tous les widgets. Les callbacks ordinaires du launcher passent
     * désormais par un rattrapage non forcé (garde de cadence).
     */
    private fun persistAndFinish(
        widgetId: Int,
        expectedProviderClassName: String,
        cityId: String,
        opacityPct: Int,
        forecastMode: ForecastMode,
        bgColorArgb: Int?,
        textColorArgb: Int?,
        cornerStyle: WidgetCornerStyle,
        cornerRadiusDp: Int,
        contentSpacing: WidgetContentSpacing,
        showCurrentConditions: Boolean,
        textSizePct: Int,
        autoTextSize: Boolean,
        showLocationRefresh: Boolean
    ) {
        val appCtx = applicationContext
        if (saveInProgress) return
        saveInProgress = true
        lifecycleScope.launch {
            try {
                // Revalidation au moment du Save (TOCTOU) : l'id doit toujours
                // pointer vers le même provider MeteoCompare qu'à l'ouverture.
                val currentProviderClassName = resolveOwnedProviderClassName(widgetId)
                    ?: run {
                        finish()
                        return@launch
                    }
                if (currentProviderClassName != expectedProviderClassName) {
                    finish()
                    return@launch
                }

                val glanceId = GlanceAppWidgetManager(appCtx).getGlanceIdBy(widgetId)

                // 1. Écriture des prefs — atomique via DataStore. Pour les
                // couleurs custom, l'absence de valeur signifie "Auto".
                updateAppWidgetState(
                    context = appCtx,
                    definition = PreferencesGlanceStateDefinition,
                    glanceId = glanceId
                ) { prefs ->
                    prefs.toMutablePreferences().apply {
                        WidgetConfiguration(
                            cityId = cityId,
                            opacityPct = opacityPct,
                            forecastMode = forecastMode,
                            backgroundColorArgb = bgColorArgb,
                            textColorArgb = textColorArgb,
                            cornerStyle = cornerStyle,
                            cornerRadiusDp = cornerRadiusDp,
                            contentSpacing = contentSpacing,
                            showCurrentConditions = showCurrentConditions,
                            textSizePct = textSizePct,
                            autoTextSize = autoTextSize,
                            showLocationRefresh = showLocationRefresh
                        ).writeTo(this)
                        // Le rendu direct compte comme dispatch : un onUpdate
                        // launcher arrivé juste après ne doit pas retrigger.
                        val now = System.currentTimeMillis()
                        this[WidgetPreferences.RefreshTickKey] = nextWidgetRefreshTick(
                            this[WidgetPreferences.RefreshTickKey], now
                        )
                        this[WidgetPreferences.LastDispatchAtKey] = now
                    }
                }

                // 2. Rend UNIQUEMENT le widget reconfiguré (pas tous les widgets).
                glanceWidgetForProviderClassName(currentProviderClassName)
                    .update(appCtx, glanceId)

                if (BuildConfig.DEBUG) {
                    Log.d("MeteoCompare/Widget", "Widget refresh completed: reason=${WidgetRefreshReason.CONFIGURATION.name}, appWidgetId=$widgetId")
                }

                // 3. Garantit la présence du worker de rafraîchissement.
                WidgetRefreshScheduler.schedule(appCtx)

                // 4. Résultat final au système + fin d'activité.
                val resultIntent = Intent()
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                setResult(Activity.RESULT_OK, resultIntent)
                finish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Unable to persist widget configuration", error)
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        }
    }

    private var saveInProgress = false

    companion object {
        private const val TAG = "MeteoCompare/WidgetConfig"
        internal const val EXTRA_DEBUG_PROVIDER_CLASS_NAME =
            "com.meteocompare.app.extra.DEBUG_WIDGET_PROVIDER"
    }
}

// ═════════════════════════════════════════════════════════════════════════════
//  Écran de configuration (Compose)
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun WidgetConfigScreen(
    widgetId: Int,
    insightMode: Boolean,
    onSave: (cityId: String, opacityPct: Int, forecastMode: ForecastMode,
             bgColorArgb: Int?, textColorArgb: Int?, cornerStyle: WidgetCornerStyle,
             cornerRadiusDp: Int, contentSpacing: WidgetContentSpacing,
             showCurrentConditions: Boolean, textSizePct: Int,
             autoTextSize: Boolean, showLocationRefresh: Boolean) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    var initialData by remember(widgetId) {
        mutableStateOf<Pair<List<City>, WidgetConfiguration>?>(null)
    }
    var loadFailed by remember(widgetId) { mutableStateOf(false) }
    var loadAttempt by remember(widgetId) { mutableIntStateOf(0) }

    LaunchedEffect(widgetId, loadAttempt) {
        loadFailed = false
        try {
            val glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(widgetId)
            val prefs = getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId)
            val entry = EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java)
            val favorites = entry.cityRepository().observeFavorites().first()
            initialData = favorites to WidgetConfiguration.fromPreferences(prefs)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("MeteoCompare/WidgetConfig", "Unable to read widget configuration", error)
            loadFailed = true
        }
    }

    val loaded = initialData
    if (loaded == null) {
        Column(
            modifier = Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (loadFailed) {
                Text(stringResource(R.string.widget_config_load_error))
                Button(onClick = { loadAttempt++ }) { Text(stringResource(R.string.action_retry)) }
            } else {
                CircularProgressIndicator()
                Text(stringResource(R.string.widget_error_loading))
            }
            TextButton(onClick = onCancel, modifier = Modifier.testTag(TAG_WIDGET_CANCEL)) {
                Text(stringResource(R.string.action_cancel))
            }
        }
        return
    }

    WidgetConfigForm(widgetId, insightMode, loaded.first, loaded.second, onSave, onCancel)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WidgetConfigForm(
    widgetId: Int,
    insightMode: Boolean,
    favorites: List<City>,
    initial: WidgetConfiguration,
    onSave: (cityId: String, opacityPct: Int, forecastMode: ForecastMode,
             bgColorArgb: Int?, textColorArgb: Int?, cornerStyle: WidgetCornerStyle,
             cornerRadiusDp: Int, contentSpacing: WidgetContentSpacing,
             showCurrentConditions: Boolean, textSizePct: Int,
             autoTextSize: Boolean, showLocationRefresh: Boolean) -> Unit,
    onCancel: () -> Unit
) {
    var selectedCityId by rememberSaveable(widgetId) {
        mutableStateOf(initial.selectableCityId(favorites))
    }
    var opacityPct by rememberSaveable(widgetId) { mutableFloatStateOf(initial.opacityPct.toFloat()) }
    var opacityInput by rememberSaveable(widgetId) { mutableStateOf(initial.opacityPct.toString()) }
    // Keep draft invalid input visible, but never save it or change the live preview.
    val opacityIsValid = opacityInput.toIntOrNull()?.let { it in 0..100 } == true
    var forecastMode by rememberSaveable(widgetId) { mutableStateOf(initial.forecastMode) }
    var showCurrentConditions by rememberSaveable(widgetId) { mutableStateOf(initial.showCurrentConditions) }
    // null = couleurs automatiques ; 0 reste une couleur transparente explicite.
    var bgColorArgb by rememberSaveable(widgetId) { mutableStateOf(initial.backgroundColorArgb) }
    var textColorArgb by rememberSaveable(widgetId) { mutableStateOf(initial.textColorArgb) }
    var cornerStyle by rememberSaveable(widgetId) { mutableStateOf(initial.cornerStyle) }
    var cornerRadiusDp by rememberSaveable(widgetId) {
        mutableFloatStateOf(initial.cornerRadiusDp.toFloat())
    }
    var contentSpacing by rememberSaveable(widgetId) { mutableStateOf(initial.contentSpacing) }
    var textSizePct by rememberSaveable(widgetId) { mutableFloatStateOf(initial.textSizePct.toFloat()) }
    var autoTextSize by rememberSaveable(widgetId) { mutableStateOf(initial.autoTextSize) }
    var showLocationRefresh by rememberSaveable(widgetId) { mutableStateOf(initial.showLocationRefresh) }
    var editingColor by rememberSaveable(widgetId) { mutableStateOf<String?>(null) }

    if (editingColor != null) {
        WidgetColorWheelDialog(
            originalArgb = if (editingColor == "bg") bgColorArgb else textColorArgb,
            onDismiss = { editingColor = null },
            onApply = { argb ->
                if (editingColor == "bg") bgColorArgb = argb else textColorArgb = argb
                editingColor = null
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag(TAG_WIDGET_CONFIG_ROOT)
            .background(MaterialTheme.colorScheme.background)
            // systemBarsPadding : décale le contenu SOUS la barre de statut
            // (heure, batterie, notifications) et AU-DESSUS de la barre de
            // navigation. Sans ce modifier, sur les activités qui ne
            // configurent pas WindowCompat.setDecorFitsSystemWindows, le
            // contenu passe sous les system bars — le titre "Configurer le
            // widget" chevauche les icônes système.
            .systemBarsPadding()
            .imePadding()
            .padding(16.dp)
            // verticalScroll : sur petits écrans (téléphone en portrait avec
            // clavier ouvert, ou écran compact), les sections + boutons
            // peuvent dépasser la hauteur disponible. Le scroll empêche que
            // les boutons Save/Cancel deviennent inaccessibles.
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = stringResource(R.string.widget_config_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.widget_config_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))

        // Le sélecteur Android montre une seule entrée « Météo » avec une
        // emprise 2×1 initiale. Expliquer ici, avant tout réglage, que les
        // anciens formats ne sont pas perdus : ils sont redimensionnables.
        // Le widget « À retenir » a un contenu fixe sur 24 h : ne pas lui
        // présenter les modes de prévision du widget météo.
        if (!insightMode) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = stringResource(R.string.widget_resize_tip_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.widget_resize_tip_body),
                        modifier = Modifier.testTag(TAG_WIDGET_RESIZE_TIP),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        // ─── Section ville ────────────────────────────────────────
        Text(
            text = stringResource(R.string.widget_config_pick_city),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))

        if (favorites.isEmpty()) {
            // Cas où l'utilisateur pose le widget sans avoir de favoris.
            // On l'oriente vers l'app plutôt que de tenter une expérience
            // dégradée (widget vide).
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.widget_config_no_favorites),
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                // Column (pas LazyColumn) parce que le Column parent est
                // verticalScroll — imbriquer un composable scrollable dans un
                // scrollable parent lève une exception au layout. Une liste
                // de favoris tient typiquement en < 10 items, pas besoin de
                // lazy loading.
                Column {
                    favorites.forEach { city ->
                        CityRow(
                            city = city,
                            selected = (if (com.meteocompare.app.data.repository.CurrentLocationStore.isCurrentCity(city.id))
                                com.meteocompare.app.data.repository.CurrentLocationStore.WIDGET_CITY_ID else city.id) == selectedCityId,
                            onClick = { selectedCityId = if (com.meteocompare.app.data.repository.CurrentLocationStore.isCurrentCity(city.id))
                                com.meteocompare.app.data.repository.CurrentLocationStore.WIDGET_CITY_ID else city.id }
                        )
                    }
                }
            }
        }

        if (selectedCityId == com.meteocompare.app.data.repository.CurrentLocationStore.WIDGET_CITY_ID) {
            Text(
                text = stringResource(R.string.current_location_widget_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth()
                    .toggleable(value = showLocationRefresh, role = Role.Switch,
                        onValueChange = { showLocationRefresh = it })
                    .testTag(TAG_WIDGET_SHOW_LOCATION_REFRESH)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.widget_config_show_location_refresh),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.width(12.dp))
                Switch(checked = showLocationRefresh, onCheckedChange = null)
            }
        }
        Spacer(Modifier.height(24.dp))

        // ─── Section horizon / mode de prévision ─────────────────────
        // Le squelette de configuration reste identique pour tous les widgets.
        // Le widget « À retenir » utilise volontairement un horizon fixe de
        // 24 heures : afficher les modes sans effet serait trompeur. On garde
        // donc la même section, avec une ligne explicative non interactive.
        Text(
            text = stringResource(R.string.widget_config_forecast_mode),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(
                if (insightMode) R.string.widget_config_insight_horizon_note
                else R.string.widget_config_forecast_mode_note
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
        ) {
            if (insightMode) {
                FixedInsightHorizonRow()
            } else {
                ForecastModeRow(
                    selected = forecastMode == ForecastMode.HOURLY,
                    tag = "$TAG_WIDGET_MODE${ForecastMode.HOURLY.name}",
                    labelRes = R.string.widget_config_forecast_mode_hourly,
                    descrRes = R.string.widget_config_forecast_mode_hourly_descr,
                    onClick = { forecastMode = ForecastMode.HOURLY }
                )
                ForecastModeRow(
                    selected = forecastMode == ForecastMode.DAILY,
                    tag = "$TAG_WIDGET_MODE${ForecastMode.DAILY.name}",
                    labelRes = R.string.widget_config_forecast_mode_daily,
                    descrRes = R.string.widget_config_forecast_mode_daily_descr,
                    onClick = { forecastMode = ForecastMode.DAILY }
                )
                ForecastModeRow(
                    selected = forecastMode == ForecastMode.MINI_FORECAST_12H,
                    tag = "$TAG_WIDGET_MODE${ForecastMode.MINI_FORECAST_12H.name}",
                    labelRes = R.string.widget_config_forecast_mode_mini_12h,
                    descrRes = R.string.widget_config_forecast_mode_mini_12h_descr,
                    onClick = { forecastMode = ForecastMode.MINI_FORECAST_12H }
                )
                ForecastModeRow(
                    selected = forecastMode == ForecastMode.HEATMAP_CHART_12H,
                    tag = "$TAG_WIDGET_MODE${ForecastMode.HEATMAP_CHART_12H.name}",
                    labelRes = R.string.widget_config_forecast_mode_heatmap_12h,
                    descrRes = R.string.widget_config_forecast_mode_heatmap_12h_descr,
                    onClick = { forecastMode = ForecastMode.HEATMAP_CHART_12H }
                )
                ForecastModeRow(
                    selected = forecastMode == ForecastMode.HEATMAP_TREND_12H,
                    tag = "$TAG_WIDGET_MODE${ForecastMode.HEATMAP_TREND_12H.name}",
                    labelRes = R.string.widget_config_forecast_mode_heatmap_trend_12h,
                    descrRes = R.string.widget_config_forecast_mode_heatmap_trend_12h_descr,
                    onClick = { forecastMode = ForecastMode.HEATMAP_TREND_12H }
                )
                ConfidenceModeRow(
                    selected = forecastMode.normalized() == ForecastMode.CONFIDENCE_ALL,
                    tag = "$TAG_WIDGET_MODE${ForecastMode.CONFIDENCE_ALL.name}",
                    onClick = { forecastMode = ForecastMode.CONFIDENCE_ALL }
                )
            }
        }

        // The separate current-conditions header exists only on tall weather widgets.
        // Keep it automatically for single-row widgets so they never become empty.
        if (!insightMode) {
            Spacer(Modifier.height(16.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = showCurrentConditions,
                            role = Role.Switch,
                            onValueChange = { showCurrentConditions = it }
                        )
                        .testTag(TAG_WIDGET_SHOW_CURRENT_CONDITIONS)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.widget_config_show_current_conditions),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = stringResource(R.string.widget_config_show_current_conditions_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = showCurrentConditions, onCheckedChange = null)
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // ─── Apparence : forme, espacement, palette et opacité ─────────
        Text(
            text = stringResource(R.string.widget_config_appearance),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = stringResource(R.string.widget_config_appearance_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))
        // Forme sans marge EXTERNE : le fond occupe toujours 100 % du widget.
        Text(
            text = stringResource(R.string.widget_config_corner_style),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(8.dp))
        // FlowRow keeps every shape reachable in the vertical form scroll.
        // A nested horizontal scroll could consume Compose test clicks when
        // performScrollTo() was trying to reveal the form section.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            WidgetCornerOption(
                label = stringResource(R.string.widget_corner_rounded),
                selected = cornerStyle == WidgetCornerStyle.ROUNDED,
                radiusDp = 20,
                tag = TAG_WIDGET_CORNER_ROUNDED,
                onClick = { cornerStyle = WidgetCornerStyle.ROUNDED }
            )
            WidgetCornerOption(
                label = stringResource(R.string.widget_corner_square),
                selected = cornerStyle == WidgetCornerStyle.SQUARE,
                radiusDp = 0,
                tag = TAG_WIDGET_CORNER_SQUARE,
                onClick = { cornerStyle = WidgetCornerStyle.SQUARE }
            )
            WidgetCornerOption(
                label = stringResource(R.string.widget_corner_soft),
                selected = cornerStyle == WidgetCornerStyle.SOFT,
                radiusDp = 9,
                tag = TAG_WIDGET_CORNER_SOFT,
                onClick = { cornerStyle = WidgetCornerStyle.SOFT }
            )
            WidgetCornerOption(
                label = stringResource(R.string.widget_corner_pill),
                selected = cornerStyle == WidgetCornerStyle.PILL,
                radiusDp = 20,
                tag = TAG_WIDGET_CORNER_PILL,
                onClick = { cornerStyle = WidgetCornerStyle.PILL }
            )
            WidgetCornerOption(
                label = stringResource(R.string.widget_corner_custom),
                selected = cornerStyle == WidgetCornerStyle.CUSTOM,
                radiusDp = cornerRadiusDp.toInt(),
                tag = TAG_WIDGET_CORNER_CUSTOM,
                onClick = { cornerStyle = WidgetCornerStyle.CUSTOM }
            )
        }
        if (cornerStyle == WidgetCornerStyle.CUSTOM) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.widget_corner_radius, cornerRadiusDp.toInt()),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.width(12.dp))
                Slider(
                    value = cornerRadiusDp,
                    onValueChange = { cornerRadiusDp = it.roundToInt().toFloat() },
                    valueRange = 0f..WidgetPreferences.MAX_CORNER_RADIUS_DP.toFloat(),
                    steps = WidgetPreferences.MAX_CORNER_RADIUS_DP - 1,
                    modifier = Modifier.weight(1f).testTag(TAG_WIDGET_CORNER_RADIUS)
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.widget_config_spacing),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                WidgetContentSpacing.LARGE to R.string.widget_spacing_large,
                WidgetContentSpacing.NORMAL to R.string.widget_spacing_normal,
                WidgetContentSpacing.COMPACT to R.string.widget_spacing_compact,
                WidgetContentSpacing.NONE to R.string.widget_spacing_none
            ).forEach { (option, labelRes) ->
                WidgetSpacingOption(
                    label = stringResource(labelRes),
                    selected = contentSpacing == option,
                    tag = "$TAG_WIDGET_SPACING${option.name}",
                    onClick = { contentSpacing = option }
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.widget_config_text_size),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = stringResource(R.string.widget_config_text_size_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().toggleable(
                value = autoTextSize,
                role = Role.Switch,
                onValueChange = { autoTextSize = it }
            ).testTag(TAG_WIDGET_TEXT_SIZE_AUTO)
        ) {
            Text(stringResource(R.string.widget_config_text_size_auto), modifier = Modifier.weight(1f))
            Switch(checked = autoTextSize, onCheckedChange = null)
        }
        if (!autoTextSize) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.widget_config_text_size_value, textSizePct.toInt()),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.width(10.dp))
                Slider(
                    value = textSizePct,
                    onValueChange = { textSizePct = (it / 5f).roundToInt() * 5f },
                    valueRange = WidgetPreferences.MIN_TEXT_SIZE_PCT.toFloat()..
                        WidgetPreferences.MAX_TEXT_SIZE_PCT.toFloat(),
                    steps = 10,
                    modifier = Modifier.weight(1f).testTag(TAG_WIDGET_TEXT_SIZE)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.widget_corner_launcher_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(18.dp))

        // ─── Section couleurs ────────────────────────────────────
        // Pastilles rapides + roue HSV pour chaque couleur. Les Int ARGB
        // existants permettent la reprise exacte de toute couleur libre.
        // Deux palettes indépendantes : fond et texte. Chacune commence par
        // "Auto" (null) qui = thème Material. Les autres options overrident.
        //
        // ─── Pourquoi deux palettes séparées plutôt qu'un preset combiné ? ──
        // On voulait laisser au user la liberté de mixer (fond bleu foncé +
        // texte blanc, ou fond blanc + texte noir). Un preset combiné forcerait
        // des combos prédéfinis, moins flexible. Le trade-off : plus de choix
        // à faire, mais l'option "Auto" pour le texte fait 90% du boulot
        // (calcule blanc/noir selon la luminance du fond choisi) — la plupart
        // des users ne toucheront jamais la palette texte.
        Text(
            text = stringResource(R.string.widget_config_colors_section),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = stringResource(R.string.widget_config_colors_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))

        Text(
            text = stringResource(R.string.widget_config_colors_bg),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(8.dp))
        ColorPaletteRow(
            options = WidgetColorPalette.Backgrounds,
            selectedArgb = bgColorArgb,
            onSelect = { bgColorArgb = it }
        )

        Spacer(Modifier.height(8.dp))
        WidgetCustomColorButton(
            color = bgColorArgb,
            labelRes = R.string.widget_config_colors_bg,
            tag = TAG_WIDGET_CUSTOM_BG,
            onClick = { editingColor = "bg" }
        )

        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.widget_config_colors_text),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(8.dp))
        ColorPaletteRow(
            options = WidgetColorPalette.Texts,
            selectedArgb = textColorArgb,
            onSelect = { textColorArgb = it }
        )
        Spacer(Modifier.height(8.dp))
        WidgetCustomColorButton(
            color = textColorArgb,
            labelRes = R.string.widget_config_colors_text,
            tag = TAG_WIDGET_CUSTOM_TEXT,
            onClick = { editingColor = "text" }
        )

        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(18.dp))

        // ─── Section opacité ────────────────────────────────────
        Text(
            text = stringResource(R.string.widget_config_opacity),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = opacityPct,
                onValueChange = {
                    val percentage = it.roundToInt().coerceIn(0, 100)
                    opacityPct = percentage.toFloat()
                    opacityInput = percentage.toString()
                },
                valueRange = 0f..100f,
                // 99 intermediate values = every integer percentage from 0 to 100.
                steps = 99,
                modifier = Modifier.weight(1f).testTag(TAG_WIDGET_OPACITY)
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = opacityInput,
                onValueChange = { entered ->
                    if (entered.length <= 3 && entered.all(Char::isDigit)) {
                        opacityInput = entered
                        entered.toIntOrNull()?.takeIf { it in 0..100 }?.let {
                            opacityPct = it.toFloat()
                        }
                    }
                },
                modifier = Modifier.width(116.dp)
                    .showWidgetKeyboardOnFocus()
                    .testTag(TAG_WIDGET_OPACITY_INPUT),
                singleLine = true,
                isError = !opacityIsValid,
                suffix = { Text("%") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text(stringResource(R.string.widget_opacity_manual_label)) }
            )
        }

        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.widget_config_preview_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(8.dp))
        // A shared preview reflects shape, spacing, colors and opacity.
        OpacityPreview(
            opacityPct = opacityPct.toInt(),
            bgColorArgb = bgColorArgb,
            textColorArgb = textColorArgb,
            cornerStyle = cornerStyle,
            cornerRadiusDp = cornerRadiusDp.toInt(),
            contentSpacing = contentSpacing,
            textSizePct = textSizePct.toInt(),
            autoTextSize = autoTextSize
        )

        Spacer(Modifier.height(24.dp))

        // ─── Boutons ─────────────────────────────────────────────
        // Ancré en fin de Column plutôt qu'en bas d'écran (weight ne marche
        // pas avec verticalScroll). Sur écran compact l'utilisateur scroll
        // pour atteindre les boutons — comportement standard des formulaires
        // longs, préférable à des boutons potentiellement cachés.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onCancel, modifier = Modifier.testTag(TAG_WIDGET_CANCEL)) {
                Text(stringResource(R.string.action_cancel))
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    selectedCityId?.let { id ->
                        onSave(id, opacityPct.toInt(), forecastMode, bgColorArgb, textColorArgb,
                            cornerStyle, cornerRadiusDp.toInt(), contentSpacing,
                            showCurrentConditions, textSizePct.toInt(), autoTextSize, showLocationRefresh)
                    }
                },
                enabled = selectedCityId != null && opacityIsValid,
                modifier = Modifier.testTag(TAG_WIDGET_SAVE)
            ) {
                Text(stringResource(R.string.widget_config_save))
            }
        }
    }
}

@Composable
internal fun FixedInsightHorizonRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(TAG_WIDGET_INSIGHT_HORIZON)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = true,
            enabled = false,
            onClick = null
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.widget_config_insight_horizon),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(R.string.widget_config_insight_horizon_descr),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ForecastModeRow(
    selected: Boolean,
    tag: String,
    labelRes: Int,
    descrRes: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick
            )
            .testTag(tag)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = null
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(descrRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Choix unique pour les deux bandes de convergence. Les chips rendent
 * explicite que température et pluie seront visibles simultanément,
 * contrairement à l'ancienne liste de trois options mutuellement exclusives.
 */
@Composable
private fun ConfidenceModeRow(
    selected: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick
            )
            .testTag(tag)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.widget_config_forecast_mode_conf_all),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(R.string.widget_config_forecast_mode_conf_all_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CityRow(city: City, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick
            )
            .testTag("$TAG_WIDGET_CITY${city.id}")
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                text = city.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
            Text(
                text = city.country,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Rectangle qui montre visuellement l'opacité choisie ET les couleurs custom
 * si l'utilisateur en a choisi. Même couleur de fond que le widget final
 * (primaryContainer par défaut, ou custom si choisi), même arrondi.
 * L'utilisateur voit INSTANTANÉMENT à quoi ressemblera son widget sur son
 * wallpaper.
 *
 * ─── Contraste automatique ────────────────────────────────────────────
 * Quand l'utilisateur choisit un fond custom mais laisse le texte en Auto,
 * on reproduit ici la même logique que dans [MeteoWidget.WidgetContent] :
 * calcul de luminance perceptuelle du fond, blanc si sombre, noir si clair.
 * Doit rester SYNCHRONE avec le rendu widget — sinon le preview trompe.
 */
@Composable
private fun OpacityPreview(
    opacityPct: Int,
    bgColorArgb: Int?,
    textColorArgb: Int?,
    cornerStyle: WidgetCornerStyle,
    cornerRadiusDp: Int,
    contentSpacing: WidgetContentSpacing,
    textSizePct: Int,
    autoTextSize: Boolean
) {
    val alpha = opacityPct / 100f
    // Résolution du fond : custom ou primaryContainer du thème.
    val baseBg = bgColorArgb?.let { Color(it) }
        ?: MaterialTheme.colorScheme.primaryContainer
    // Résolution du texte : custom > contraste auto > onPrimaryContainer du thème.
    val fg = when {
        textColorArgb != null -> Color(textColorArgb)
        bgColorArgb != null -> {
            if (baseBg.luminance() > 0.5f)
                Color.Black
            else Color.White
        }
        alpha < 0.15f -> MaterialTheme.colorScheme.onBackground
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    // Le preview montre les coins appliqués par l'app, sans marge externe.
    // Le masque éventuel du lanceur n'est pas simulable dans une Activity.
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().height(84.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        val radius = widgetCornerRadiusDp(cornerStyle, cornerRadiusDp, maxWidth.value, maxHeight.value)
        val fontScale = widgetTextScale(maxWidth.value, maxHeight.value, autoTextSize, textSizePct)
        Box(
            modifier = Modifier.fillMaxSize()
                .clip(RoundedCornerShape(radius.dp))
                .background(baseBg.copy(alpha = alpha)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.widget_config_opacity_preview),
                    color = fg,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = (MaterialTheme.typography.titleSmall.fontSize.value * fontScale).sp
                    ),
                    fontWeight = FontWeight.Medium
                )
                val spacingLabel = when (contentSpacing) {
                    WidgetContentSpacing.LARGE -> R.string.widget_spacing_large
                    WidgetContentSpacing.NONE -> R.string.widget_spacing_none
                    WidgetContentSpacing.COMPACT -> R.string.widget_spacing_compact
                    WidgetContentSpacing.NORMAL -> R.string.widget_spacing_normal
                }
                Text(
                    text = stringResource(spacingLabel),
                    color = fg.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = (MaterialTheme.typography.bodySmall.fontSize.value * fontScale).sp
                    )
                )
            }
        }
    }
}

/**
 * Rangée horizontale de chips colorées représentant les options de palette.
 *
 * ─── Décisions de rendu ───────────────────────────────────────────────
 * - Row horizontale + horizontalScroll : sur un téléphone portrait, 9 chips
 *   à côté ne rentrent pas. Scroll horizontal libère la contrainte de
 *   largeur.
 * - Taille des chips : 40dp × 40dp — assez grand pour un tap confortable
 *   (Material recommande ≥ 48dp pour les vraies zones de tap ; 40 marche
 *   ici parce qu'on rembourre avec spacedBy(8dp) qui étend implicitement
 *   la zone touchable au vide entre les chips grâce à l'onClick sur le Box).
 * - Chip "Auto" (argb == null) : dessinée avec un motif diagonal (Box
 *   à deux couches, TopStart/BottomEnd rotates 45°). Version simplifiée
 *   ici — juste un point d'interrogation stylisé "A" dans un cercle
 *   qui contraste avec la surface — pas besoin de reproduire un damier
 *   Photoshop-style pour signifier "aucune couleur".
 * - Sélection : anneau de 2dp autour du chip choisi, couleur primary du
 *   thème. Standard Material pour un état "selected" sur un swatch.
 */
@Composable
private fun ColorPaletteRow(
    options: List<WidgetColorOption>,
    selectedArgb: Int?,
    onSelect: (Int?) -> Unit
) {
    val scrollState = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        options.forEach { option ->
            ColorSwatch(
                option = option,
                selected = option.argb == selectedArgb,
                onClick = { onSelect(option.argb) }
            )
        }
    }
}

@Composable
private fun ColorSwatch(
    option: WidgetColorOption,
    selected: Boolean,
    onClick: () -> Unit
) {
    val selectionBorder = MaterialTheme.colorScheme.primary
    val autoFill = MaterialTheme.colorScheme.surfaceContainerHigh
    val autoStroke = MaterialTheme.colorScheme.onSurfaceVariant
    val label = stringResource(option.labelRes)

    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .then(
                if (selected) Modifier.border(
                    2.dp, selectionBorder, RoundedCornerShape(20.dp)
                ) else Modifier
            )
            .background(
                color = option.argb?.let { Color(it) }
                    ?: autoFill
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        if (option.argb == null) {
            // Chip "Auto" : simple lettre "A" en contraste avec le fond,
            // pour signaler visuellement "pas de couleur choisie, l'app
            // décide". Pas de damier ni de motif — trop chargé pour un
            // 40dp × 40dp.
            Text(
                text = "A",
                color = autoStroke,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

internal const val TAG_WIDGET_CUSTOM_BG = "widget_custom_bg"
internal const val TAG_WIDGET_CUSTOM_TEXT = "widget_custom_text"
internal const val TAG_WIDGET_CORNER_ROUNDED = "widget_corner_rounded"
internal const val TAG_WIDGET_CORNER_SQUARE = "widget_corner_square"
internal const val TAG_WIDGET_CORNER_SOFT = "widget_corner_soft"
internal const val TAG_WIDGET_CORNER_PILL = "widget_corner_pill"
internal const val TAG_WIDGET_CORNER_CUSTOM = "widget_corner_custom"
internal const val TAG_WIDGET_CORNER_RADIUS = "widget_corner_radius"
internal const val TAG_WIDGET_SPACING = "widget_spacing_"
internal const val TAG_WIDGET_CONFIG_ROOT = "widget_config_root"
internal const val TAG_WIDGET_SHOW_LOCATION_REFRESH = "widget_show_location_refresh"
internal const val TAG_WIDGET_SHOW_CURRENT_CONDITIONS = "widget_show_current_conditions"
internal const val TAG_WIDGET_RESIZE_TIP = "widget_resize_tip"
internal const val TAG_WIDGET_CITY = "widget_city_"
internal const val TAG_WIDGET_OPACITY = "widget_opacity"
internal const val TAG_WIDGET_OPACITY_INPUT = "widget_opacity_input"
internal const val TAG_WIDGET_MODE = "widget_mode_"
internal const val TAG_WIDGET_INSIGHT_HORIZON = "widget_insight_horizon"
internal const val TAG_WIDGET_SAVE = "widget_save"
internal const val TAG_WIDGET_CANCEL = "widget_cancel"

internal const val TAG_WIDGET_TEXT_SIZE = "widget_text_size"
internal const val TAG_WIDGET_TEXT_SIZE_AUTO = "widget_text_size_auto"

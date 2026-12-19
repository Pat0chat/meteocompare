package com.meteocompare.app.ui.settings

import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.LocalWeatherUnits

import androidx.compose.foundation.selection.selectable

import com.meteocompare.app.domain.model.ClockFormatPreference
import com.meteocompare.app.domain.model.UnitSystem
import com.meteocompare.app.domain.model.CustomUnitPreferences
import com.meteocompare.app.domain.model.TemperatureChoice
import com.meteocompare.app.domain.model.WindChoice
import com.meteocompare.app.domain.model.PrecipitationChoice
import com.meteocompare.app.domain.model.PressureChoice
import com.meteocompare.app.domain.model.HeightChoice
import com.meteocompare.app.domain.model.DistanceChoice
import com.meteocompare.app.domain.model.UnitChoice

import android.annotation.SuppressLint
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.meteocompare.app.notification.rememberPersistentWeatherActions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocompare.app.ui.components.NetworkDiagnosticsCopyButton
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.Coverage
import com.meteocompare.app.domain.model.ForecastEngine
import com.meteocompare.app.domain.model.LanguagePreference
import com.meteocompare.app.domain.model.RefreshInterval
import com.meteocompare.app.domain.model.ThemePreference
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.ui.components.AppToastEffect
import com.meteocompare.app.ui.components.AppToastEvent
import com.meteocompare.app.ui.components.rememberAppToastDispatcher
import com.meteocompare.app.ui.components.ModernSlidingSelector
import com.meteocompare.app.ui.components.ModernStateChip
import com.meteocompare.app.ui.components.OpenMeteoAttribution
import com.meteocompare.app.ui.theme.color
import kotlinx.coroutines.launch

// ═════════════════════════════════════════════════════════════════════════════
//  Tri des modèles
// ═════════════════════════════════════════════════════════════════════════════

/**
 * Mode de tri/regroupement de la liste des modèles.
 *
 *   - [ZONE]     : groupé par Coverage (France → Europe → Monde). C'est le
 *                  défaut : la plupart des utilisateurs veulent scanner les
 *                  modèles pertinents pour LEUR zone rapidement.
 *   - [FAMILLE]  : groupé par ModelFamily (institution productrice) — utile
 *                  pour activer/désactiver tous les modèles d'une institution
 *                  en un coup d'œil, ou comparer les diversité méthodologiques.
 *   - [FINESSE]  : trié par résolution native (finesse) du plus fin au plus
 *                  grossier, sans regroupement. Utile pour privilégier les
 *                  modèles haute-résolution pour une localisation qu'ils
 *                  couvrent bien.
 *
 * Le tri est purement visuel — la liste des modèles activés reste identique,
 * seul l'ordre d'affichage et les headers change.
 */
enum class ModelSortMode {
    ZONE, FAMILLE, FINESSE;

    companion object {
        val Saver: Saver<ModelSortMode, String> = Saver(
            save = { it.name },
            restore = { runCatching { valueOf(it) }.getOrDefault(ZONE) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val enabled by viewModel.enabledModels.collectAsStateWithLifecycle()
    val unitSystem by viewModel.unitSystem.collectAsStateWithLifecycle()
    val customUnits by viewModel.customUnits.collectAsStateWithLifecycle()
    val clockFormat by viewModel.clockFormatPreference.collectAsStateWithLifecycle()
    val theme by viewModel.themePreference.collectAsStateWithLifecycle()
    val language by viewModel.languagePreference.collectAsStateWithLifecycle()
    val refreshInterval by viewModel.refreshInterval.collectAsStateWithLifecycle()
    val forecastEngine by viewModel.forecastEngine.collectAsStateWithLifecycle()
    val notificationSettings by viewModel.notificationSettings.collectAsStateWithLifecycle()
    val favoriteCities by viewModel.favoriteCities.collectAsStateWithLifecycle()
    val persistentWeatherCities by viewModel.persistentWeatherCities.collectAsStateWithLifecycle()
    AppToastEffect(viewModel.feedback)
    var showDonationDialog by rememberSaveable { mutableStateOf(false) }
    var biasRefreshRequested by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val persistentWeather = rememberPersistentWeatherActions()
    val scope = rememberCoroutineScope()
    val showToast = rememberAppToastDispatcher()
    var modelCommitInProgress by remember { mutableStateOf(false) }

    // Les modèles sont édités localement puis persistés en un seul lot.
    // Cela évite que chaque checkbox réveille les écrans météo encore vivants
    // dans la back stack et déclenche une nouvelle requête avec une sélection
    // intermédiaire.
    val commitModelsAndBack: () -> Unit = {
        if (!modelCommitInProgress) {
            modelCommitInProgress = true
            scope.launch {
                val result = viewModel.commitModelSelectionResult()
                if (result == ModelSelectionCommitResult.FAILED) {
                    modelCommitInProgress = false
                } else {
                    // Le dispatcher est porté par AppToastLayer : la confirmation
                    // reste affichée même après le pop immédiat de Settings.
                    modelSelectionCommitFeedback(result)?.let(showToast)
                    onBack()
                }
            }
        }
    }
    BackHandler(onBack = commitModelsAndBack)

    // Notifications : l'état système est relu à chaque retour sur l'écran
    // (l'utilisateur a pu les autoriser depuis les réglages Android).
    var notificationsBlocked by remember { mutableStateOf(!context.canPostNotifications()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsBlocked = !context.canPostNotifications()
    }
    var pendingNotificationEnableAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsBlocked = !context.canPostNotifications()
        val pending = pendingNotificationEnableAction
        pendingNotificationEnableAction = null
        if (granted) {
            pending?.invoke()
        } else {
            notificationPermissionFeedback(granted = false, hadPendingEnable = pending != null)
                ?.let(showToast)
        }
    }
    // Android 13+ : une activation n'est persistée qu'après l'accord de la
    // permission. En cas de refus, le réglage MeteoCompare reste désactivé au
    // lieu d'afficher un état « activé mais impossible à délivrer ».
    // The request is gated by shouldRequestNotificationPermission (API 33+).
    @SuppressLint("InlinedApi")
    val withNotificationPermission: (Boolean, (Boolean) -> Unit) -> Unit = { enabled, action ->
        if (!enabled) {
            pendingNotificationEnableAction = null
            action(false)
        } else {
            val permissionGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (shouldRequestNotificationPermission(Build.VERSION.SDK_INT, permissionGranted)) {
                pendingNotificationEnableAction = { action(true) }
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                action(true)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.action_settings)) },
                navigationIcon = {
                    IconButton(
                        onClick = commitModelsAndBack,
                        modifier = Modifier.testTag(TAG_SETTINGS_BACK)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.nav_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        SettingsContent(
            enabledModels = enabled,
            onToggle = viewModel::onModelToggled,
            unitSystem = unitSystem,
            customUnits = customUnits,
            onCustomUnitsSelected = viewModel::onCustomUnitsSelected,
            clockFormat = clockFormat,
            onClockFormatSelected = viewModel::onClockFormatSelected,
            onUnitSystemSelected = viewModel::onUnitSystemSelected,
            theme = theme,
            onThemeSelected = viewModel::onThemeSelected,
            language = language,
            onLanguageSelected = { preference ->
                scope.launch {
                    // La préférence canonique est écrite avant recreate().
                    // attachBaseContext() relit alors immédiatement la nouvelle
                    // valeur, sans copie concurrente dans AppCompat/DataStore.
                    if (viewModel.commitModelSelection() &&
                        viewModel.onLanguageSelected(preference)
                    ) {
                        (context as? android.app.Activity)?.recreate()
                    }
                }
            },
            refreshInterval = refreshInterval,
            onRefreshIntervalSelected = viewModel::onRefreshIntervalSelected,
            forecastEngine = forecastEngine,
            onForecastEngineSelected = viewModel::onForecastEngineSelected,
            biasRefreshRequested = biasRefreshRequested,
            onBiasRefreshClick = {
                viewModel.onBiasRefreshRequested()
                biasRefreshRequested = true
            },
            onDonateClick = { showDonationDialog = true },
            padding = padding,
            notificationSection = {
                NotificationSettingsSection(
                    settings = notificationSettings,
                    favorites = favoriteCities,
                    notificationsBlocked = notificationsBlocked,
                    onDailySummaryToggled = { withNotificationPermission(it, viewModel::onDailySummaryToggled) },
                    onDailySummaryTimeSelected = viewModel::onDailySummaryTimeSelected,
                    onDivergenceAlertsToggled = {
                        withNotificationPermission(it, viewModel::onDivergenceAlertsToggled)
                    },
                    onForecastChangeAlertsToggled = {
                        withNotificationPermission(it, viewModel::onForecastChangeAlertsToggled)
                    },
                    onCityToggled = viewModel::onNotificationCityToggled,
                    onOpenSystemSettings = {
                        if (!context.openAppNotificationSettings()) {
                            showToast(AppToastEvent.error(R.string.toast_notification_settings_open_error))
                        }
                    }
                )
                HorizontalDivider()
                PersistentWeatherSettingsSection(persistentWeatherCities, persistentWeather)
                HorizontalDivider()
            }
        )
    }

    if (showDonationDialog) {
        DonationDialog(onDismiss = { showDonationDialog = false })
    }
}

@Composable
internal fun SettingsContent(
    enabledModels: Set<WeatherModel>,
    onToggle: (WeatherModel, Boolean) -> Unit,
    theme: ThemePreference,
    onThemeSelected: (ThemePreference) -> Unit,
    language: LanguagePreference,
    onLanguageSelected: (LanguagePreference) -> Unit,
    refreshInterval: RefreshInterval,
    onRefreshIntervalSelected: (RefreshInterval) -> Unit,
    forecastEngine: ForecastEngine = ForecastEngine.DEFAULT,
    onForecastEngineSelected: (ForecastEngine) -> Unit = {},
    biasRefreshRequested: Boolean,
    onBiasRefreshClick: () -> Unit,
    onDonateClick: () -> Unit,
    padding: PaddingValues,
    /** Section Notifications, fournie par l'écran (état, permission, planification). */
    notificationSection: @Composable () -> Unit = {},
    unitSystem: UnitSystem = UnitSystem.METRIC,
    onUnitSystemSelected: (UnitSystem) -> Unit = {},
    customUnits: CustomUnitPreferences = CustomUnitPreferences(),
    onCustomUnitsSelected: (CustomUnitPreferences) -> Unit = {},
    clockFormat: ClockFormatPreference = ClockFormatPreference.AUTO,
    onClockFormatSelected: (ClockFormatPreference) -> Unit = {}
) {
    // État du tri des modèles — survit à la rotation et au dark-mode toggle.
    // Défaut ZONE parce que 90% des utilisateurs raisonnent d'abord "modèles
    // pour ma région" (l'app est franco-centrée à l'origine, la zone est
    // souvent le filtre le plus actionnable).
    var sortMode by rememberSaveable(stateSaver = ModelSortMode.Saver) {
        mutableStateOf(ModelSortMode.ZONE)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(TAG_SETTINGS_ROOT),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + 16.dp
        )
    ) {
        item {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.settings_appearance),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                ThemeSelector(selected = theme, onSelect = onThemeSelected)
            }
        }
        item { HorizontalDivider() }

        item {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.settings_language),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                LanguageSelector(selected = language, onSelect = onLanguageSelected)
            }
        }
        item { HorizontalDivider() }

        item {
            Column(modifier = Modifier.padding(16.dp).testTag("settings_clock_format")) {
                Text(
                    stringResource(R.string.settings_clock_format),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.settings_clock_format_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                ClockFormatSelector(clockFormat, onClockFormatSelected)
            }
        }
        item { HorizontalDivider() }

        item {
            Column(modifier = Modifier.padding(16.dp).testTag("settings_units")) {
                Text(stringResource(R.string.settings_units), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                UnitSystemSelector(unitSystem, onUnitSystemSelected, customUnits, onCustomUnitsSelected)
            }
        }
        item { HorizontalDivider() }

        item {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.settings_refresh_interval_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_refresh_interval_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                RefreshIntervalSelector(
                    selected = refreshInterval,
                    onSelect = onRefreshIntervalSelected
                )
            }
        }
        item { HorizontalDivider() }

        item { notificationSection() }

        item {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.settings_forecast_engine_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_forecast_engine_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                ForecastEngineSelector(
                    selected = forecastEngine,
                    onSelect = onForecastEngineSelected
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Surface(
                            modifier = Modifier.size(30.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Σ",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(
                                    R.string.engine_comparison_selected,
                                    forecastEngineLabel(forecastEngine)
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = forecastEngineDescription(forecastEngine),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
        item { HorizontalDivider() }

        // ─── Section "Modèles météo" ────────────────────────────────────
        // Header + description + sélecteur de tri. Le sélecteur est intégré
        // ici pour rester proche du contexte "cette liste concerne les
        // modèles" — le déplacer plus haut/bas romprait le fil narratif.
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                Text(
                    text = stringResource(R.string.settings_models_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_models_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.model_metadata_explanation),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                ModelSortSelector(selected = sortMode, onSelect = { sortMode = it })
            }
        }

        // Rendu de la liste avec headers de section selon le tri. Une seule
        // méthode qui écrit dans le LazyListScope — évite de dupliquer la
        // logique de LazyColumn.items par mode.
        renderModelList(
            enabledModels = enabledModels,
            sortMode = sortMode,
            onToggle = onToggle
        )

        item {
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.settings_models_min_warning),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Section "À propos"
        item {
            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.settings_about_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.settings_about_version,
                        com.meteocompare.app.BuildConfig.VERSION_NAME
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_about_data_source),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OpenMeteoAttribution(
                    home = false,
                    text = stringResource(R.string.open_meteo_link_label),
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_about_marine),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_about_models_credit),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.settings_privacy_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_privacy_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.network_diagnostics_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.network_diagnostics_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                NetworkDiagnosticsCopyButton()

                Spacer(Modifier.height(20.dp))

                OutlinedButton(
                    onClick = onDonateClick,
                    modifier = Modifier.fillMaxWidth().testTag(TAG_SETTINGS_DONATE)
                ) {
                    Icon(
                        Icons.Outlined.FavoriteBorder,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_support_dev))
                }
            }
        }

        // Action de maintenance volontairement placée tout en bas : elle ne
        // fait pas partie des réglages courants et doit rester exceptionnelle.
        item {
            HorizontalDivider()
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.settings_bias_refresh_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_bias_refresh_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onBiasRefreshClick,
                    enabled = !biasRefreshRequested,
                    modifier = Modifier.fillMaxWidth().testTag(TAG_SETTINGS_BIAS_REFRESH)
                ) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_bias_refresh_action))
                }
                if (biasRefreshRequested) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.settings_bias_refresh_queued),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

/**
 * Rend la liste des modèles dans le LazyListScope courant avec des headers
 * de section selon le [sortMode]. Extraite en extension pour rester dans le
 * même LazyColumn que le reste des sections settings (sans avoir à imbriquer
 * un LazyColumn dans un LazyColumn, ce qui serait un antipattern).
 *
 * ─── Note sur le tri ────────────────────────────────────────────────────
 * Pour ZONE et FAMILLE, on trie par (clé de groupe, resolutionKm, ordinal) —
 * dans chaque groupe on privilégie la finesse, et l'ordinal sert de
 * tie-breaker stable (ex. AROME_FRANCE_HD et AROME_FRANCE ont la même résol
 * effective 1.5-2.5, on veut un ordre reproductible).
 *
 * Pour FINESSE, tri global par (resolutionKm ASC, ordinal) — le modèle le
 * plus fin en tête. Pas de headers (mode plat).
 */
private fun androidx.compose.foundation.lazy.LazyListScope.renderModelList(
    enabledModels: Set<WeatherModel>,
    sortMode: ModelSortMode,
    onToggle: (WeatherModel, Boolean) -> Unit
) {
    val allModels = WeatherModel.entries.toList()

    when (sortMode) {
        ModelSortMode.ZONE -> {
            // Groupé par Coverage — l'ordre déclaré de l'enum est déjà
            // "plus local vers plus étendu", ce qui est le bon ordre pour
            // afficher France → Europe → Monde.
            val grouped = allModels.groupBy { it.coverage }
                .toSortedMap(compareBy { it.ordinal })
            grouped.forEach { (coverage, models) ->
                item(key = "zone_${coverage.name}") {
                    ModelGroupHeader(text = coverageLabel(coverage))
                }
                val sorted = models.sortedWith(
                    compareBy({ it.resolutionKm }, { it.ordinal })
                )
                sorted.forEach { model ->
                    item(key = "model_${model.name}") {
                        CompactModelRow(
                            model = model,
                            enabled = model in enabledModels,
                            canDisable = enabledModels.size > 1 || model !in enabledModels,
                            onToggle = { onToggle(model, it) }
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
        ModelSortMode.FAMILLE -> {
            val grouped = allModels.groupBy { it.family }
                .toSortedMap(compareBy { it.ordinal })
            grouped.forEach { (family, models) ->
                item(key = "family_${family.name}") {
                    ModelGroupHeader(text = family.displayName)
                }
                val sorted = models.sortedWith(
                    compareBy({ it.resolutionKm }, { it.ordinal })
                )
                sorted.forEach { model ->
                    item(key = "model_${model.name}") {
                        CompactModelRow(
                            model = model,
                            enabled = model in enabledModels,
                            canDisable = enabledModels.size > 1 || model !in enabledModels,
                            onToggle = { onToggle(model, it) }
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
        ModelSortMode.FINESSE -> {
            val sorted = allModels.sortedWith(
                compareBy({ it.resolutionKm }, { it.ordinal })
            )
            sorted.forEach { model ->
                item(key = "model_${model.name}") {
                    CompactModelRow(
                        model = model,
                        enabled = model in enabledModels,
                        canDisable = enabledModels.size > 1 || model !in enabledModels,
                        onToggle = { onToggle(model, it) }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

/**
 * Header de groupe dans la liste des modèles — texte léger, discret. Rendu
 * en labelMedium pour rester subordonné aux titres de section principaux
 * (settings_models_title en titleMedium/SemiBold), tout en restant
 * visuellement distinct des lignes de modèles.
 */
@Composable
private fun ModelGroupHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

/** Une ligne modèle accessible, sans ellipses ni raccourcis ambigus sur la temporalité. */
@Composable
private fun CompactModelRow(
    model: WeatherModel,
    enabled: Boolean,
    canDisable: Boolean,
    onToggle: (Boolean) -> Unit,
    units: WeatherUnits = LocalWeatherUnits.current
) {
    val clickable = canDisable || !enabled
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .let { if (clickable) it.clickable { onToggle(!enabled) } else it }
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag("$TAG_SETTINGS_MODEL${model.name}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = model.color(),
            modifier = Modifier.size(10.dp).clip(CircleShape)
        ) {}
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = model.displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            if (model == WeatherModel.BOM_ACCESS) {
                Text(stringResource(R.string.model_discontinued_lot1),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(
                    R.string.model_metadata_provider_resolution,
                    model.family.institutionName,
                    formatResolution(model.resolutionKm, units = units)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(
                    R.string.model_metadata_temporal,
                    nativeTimeStepLabel(model),
                    formatForecastHorizon(model.forecastHorizonHours),
                    model.updateFrequencyHours
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Checkbox(
            checked = enabled,
            onCheckedChange = if (clickable) onToggle else null
        )
    }
}

/** Pas de sortie *natif* du modèle : la série Open-Meteo est parfois interpolée à 1 h. */
@Composable
private fun nativeTimeStepLabel(model: WeatherModel): String = when {
    model.threeHourlyFromHour != null && model.sixHourlyFromHour != null ->
        stringResource(
            R.string.model_step_hourly_three_six,
            model.threeHourlyFromHour,
            model.sixHourlyFromHour
        )
    model.threeHourlyFromHour != null ->
        stringResource(R.string.model_step_hourly_three, model.threeHourlyFromHour)
    model.nativeStepMinutes == 15 -> stringResource(R.string.model_step_15_minutes)
    model.nativeStepMinutes == 60 -> stringResource(R.string.model_step_1_hour)
    model.nativeStepMinutes == 180 -> stringResource(R.string.model_step_3_hours)
    model.nativeStepMinutes == 360 -> stringResource(R.string.model_step_6_hours)
    else -> stringResource(R.string.model_step_minutes, model.nativeStepMinutes)
}

/**
 * Format compact de la résolution : conserve les décimales réellement utiles
 * (1.5 km, 2.5 km, 5.5 km) mais évite les faux « .0 » (2 km, 7 km, 9 km).
 */
private fun formatResolution(km: Double, units: WeatherUnits): String =
    units.format(km, WeatherUnit.DISTANCE, if (km % 1.0 == 0.0 && !units.distanceInMiles) 0 else 1)

/** Horizon natif affiché sans le confondre avec le `forecast_days` entier de l'API. */
@Composable
private fun formatForecastHorizon(hours: Int): String = when {
    hours % 24 == 0 -> stringResource(R.string.model_horizon_days, hours / 24)
    hours % 12 == 0 -> stringResource(R.string.model_horizon_days_decimal, hours / 24.0)
    else -> stringResource(R.string.model_horizon_hours, hours)
}

@Composable
private fun coverageLabel(coverage: Coverage): String = stringResource(
    when (coverage) {
        Coverage.FRANCE -> R.string.model_coverage_france
        Coverage.EUROPE -> R.string.model_coverage_europe
        Coverage.UNITED_STATES -> R.string.model_coverage_united_states
        Coverage.GLOBAL -> R.string.model_coverage_global
    }
)

/** Sélecteur de mode de tri des modèles. */
@Composable
private fun ModelSortSelector(
    selected: ModelSortMode,
    onSelect: (ModelSortMode) -> Unit
) {
    val options = listOf(ModelSortMode.ZONE, ModelSortMode.FAMILLE, ModelSortMode.FINESSE)
    ModernSlidingSelector(
        options = options,
        selected = selected,
        onSelected = onSelect,
        label = { mode ->
            stringResource(
                when (mode) {
                    ModelSortMode.ZONE -> R.string.model_sort_zone
                    ModelSortMode.FAMILLE -> R.string.model_sort_family
                    ModelSortMode.FINESSE -> R.string.model_sort_finesse
                }
            )
        },
        accent = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth(),
        itemModifier = { mode -> Modifier.testTag("$TAG_SETTINGS_SORT${mode.name}") }
    )
}

@Composable
internal fun ClockFormatSelector(
    selected: ClockFormatPreference,
    onSelect: (ClockFormatPreference) -> Unit
) {
    Column(Modifier.selectableGroup()) {
        ClockFormatPreference.entries.forEach { preference ->
            Row(
                modifier = Modifier.fillMaxWidth()
                    .selectable(
                        selected = selected == preference,
                        role = androidx.compose.ui.semantics.Role.RadioButton,
                        onClick = { onSelect(preference) }
                    )
                    .testTag("settings_clock_${preference.name}")
                    .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.RadioButton(
                    selected = selected == preference, onClick = null
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(when (preference) {
                    ClockFormatPreference.AUTO -> R.string.settings_clock_auto
                    ClockFormatPreference.HOUR_12 -> R.string.settings_clock_12
                    ClockFormatPreference.HOUR_24 -> R.string.settings_clock_24
                }))
            }
        }
    }
}

/** Retain the existing trailing-lambda API used by previews and integration tests. */
@Composable
internal fun UnitSystemSelector(selected: UnitSystem, onSelect: (UnitSystem) -> Unit) {
    UnitSystemSelector(selected, onSelect, CustomUnitPreferences()) { onSelect(UnitSystem.CUSTOM) }
}

@Composable
internal fun UnitSystemSelector(
    selected: UnitSystem,
    onSelect: (UnitSystem) -> Unit,
    customUnits: CustomUnitPreferences,
    onCustomUnitsSelected: (CustomUnitPreferences) -> Unit
) {
    var showCustomDialog by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.selectableGroup()) {
        UnitSystem.entries.forEach { system ->
            Row(
                modifier = Modifier.fillMaxWidth()
                    .selectable(selected = system == selected,
                        role = androidx.compose.ui.semantics.Role.RadioButton,
                        onClick = {
                            if (system == UnitSystem.CUSTOM) showCustomDialog = true
                            else onSelect(system)
                        })
                    .testTag("settings_units_${system.name}").padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.RadioButton(selected = system == selected, onClick = null)
                Spacer(Modifier.width(8.dp))
                if (system == UnitSystem.CUSTOM) {
                    Text(stringResource(R.string.settings_units_custom))
                } else {
                    val example = WeatherUnits(system)
                    Text(stringResource(when (system) {
                        UnitSystem.METRIC -> R.string.settings_units_metric
                        UnitSystem.IMPERIAL -> R.string.settings_units_imperial
                        UnitSystem.UK_MIXED -> R.string.settings_units_uk
                        UnitSystem.CUSTOM -> error("Handled above")
                    }, example.temperatureUnit, example.windUnit, example.precipitationUnit, example.distanceUnit))
                }
            }
        }
    }
    if (showCustomDialog) {
        CustomUnitsDialog(
            initial = customUnits,
            onDismiss = { showCustomDialog = false },
            onConfirm = { choices ->
                onCustomUnitsSelected(choices)
                showCustomDialog = false
            }
        )
    }
}

@Composable
internal fun CustomUnitsDialog(
    initial: CustomUnitPreferences,
    onDismiss: () -> Unit,
    onConfirm: (CustomUnitPreferences) -> Unit
) {
    var choices by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        modifier = Modifier.testTag("settings_custom_units_dialog"),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_units_custom_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                CustomUnitDropdown(stringResource(R.string.settings_units_temperature), "temperature",
                    TemperatureChoice.entries, choices.temperature) { choices = choices.copy(temperature = it) }
                CustomUnitDropdown(stringResource(R.string.settings_units_wind), "wind",
                    WindChoice.entries, choices.wind) { choices = choices.copy(wind = it) }
                CustomUnitDropdown(stringResource(R.string.settings_units_precipitation), "precipitation",
                    PrecipitationChoice.entries, choices.precipitation) { choices = choices.copy(precipitation = it) }
                CustomUnitDropdown(stringResource(R.string.settings_units_pressure), "pressure",
                    PressureChoice.entries, choices.pressure) { choices = choices.copy(pressure = it) }
                CustomUnitDropdown(stringResource(R.string.settings_units_height), "height",
                    HeightChoice.entries, choices.height) { choices = choices.copy(height = it) }
                CustomUnitDropdown(stringResource(R.string.settings_units_distance), "distance",
                    DistanceChoice.entries, choices.distance) { choices = choices.copy(distance = it) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(choices) }, modifier = Modifier.testTag("settings_custom_units_save")) {
                Text(stringResource(R.string.settings_units_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("settings_custom_units_cancel")) {
                Text(stringResource(R.string.settings_units_cancel))
            }
        }
    )
}

@Composable
private fun <T> CustomUnitDropdown(
    label: String,
    key: String,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit
) where T : Enum<T>, T : UnitChoice {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        OutlinedButton(
            modifier = Modifier.fillMaxWidth().testTag("settings_custom_$key"),
            onClick = { expanded = true }
        ) { Text(selected.symbol) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(if (option == WindChoice.KNOTS) {
                        stringResource(R.string.settings_units_wind_knots)
                    } else option.symbol) },
                    modifier = Modifier.testTag("settings_custom_${key}_${option.name}"),
                    onClick = { onSelect(option); expanded = false }
                )
            }
        }
    }
}

@Composable
private fun ThemeSelector(
    selected: ThemePreference,
    onSelect: (ThemePreference) -> Unit
) {
    val options = listOf(ThemePreference.SYSTEM, ThemePreference.LIGHT, ThemePreference.DARK)
    ModernSlidingSelector(
        options = options,
        selected = selected,
        onSelected = onSelect,
        label = { pref ->
            stringResource(
                when (pref) {
                    ThemePreference.SYSTEM -> R.string.theme_system
                    ThemePreference.LIGHT -> R.string.theme_light
                    ThemePreference.DARK -> R.string.theme_dark
                }
            )
        },
        accent = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth(),
        itemModifier = { pref -> Modifier.testTag("$TAG_SETTINGS_THEME${pref.name}") }
    )
}

@Composable
private fun LanguageSelector(
    selected: LanguagePreference,
    onSelect: (LanguagePreference) -> Unit
) {
    val options = LanguagePreference.entries
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Keep compact labels and touch targets readable on phones.
        val rows = if (maxWidth >= 64.dp * options.size) listOf(options) else options.chunked(4)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            rows.forEach { row ->
                ModernSlidingSelector(
                    options = row,
                    selected = selected,
                    onSelected = onSelect,
                    label = { pref ->
                        stringResource(
                            when (pref) {
                                LanguagePreference.SYSTEM -> R.string.language_system_short
                                LanguagePreference.FRENCH -> R.string.language_french_short
                                LanguagePreference.ENGLISH -> R.string.language_english_short
                                LanguagePreference.SPANISH -> R.string.language_spanish_short
                                LanguagePreference.GERMAN -> R.string.language_german_short
                                LanguagePreference.ITALIAN -> R.string.language_italian_short
                                LanguagePreference.TURKISH -> R.string.language_turkish_short
                                LanguagePreference.RUSSIAN -> R.string.language_russian_short
                            }
                        )
                    },
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                    itemModifier = { pref -> Modifier.testTag("$TAG_SETTINGS_LANGUAGE${pref.name}") },
                    accessibilityLabel = { pref ->
                        stringResource(
                            when (pref) {
                                LanguagePreference.SYSTEM -> R.string.language_system
                                LanguagePreference.FRENCH -> R.string.language_french
                                LanguagePreference.ENGLISH -> R.string.language_english
                                LanguagePreference.SPANISH -> R.string.language_spanish
                                LanguagePreference.GERMAN -> R.string.language_german
                                LanguagePreference.ITALIAN -> R.string.language_italian
                                LanguagePreference.TURKISH -> R.string.language_turkish
                                LanguagePreference.RUSSIAN -> R.string.language_russian
                            }
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun ForecastEngineSelector(
    selected: ForecastEngine,
    onSelect: (ForecastEngine) -> Unit
) {
    androidx.compose.foundation.layout.FlowRow(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
    ) {
        ForecastEngine.entries.forEach { engine ->
            ModernStateChip(
                selected = selected == engine,
                onClick = { onSelect(engine) },
                label = forecastEngineLabel(engine),
                accent = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("$TAG_SETTINGS_ENGINE${engine.name}")
            )
        }
    }
}

@Composable
private fun forecastEngineLabel(engine: ForecastEngine): String = stringResource(
    when (engine) {
        ForecastEngine.MULTI_CONSENSUS -> R.string.forecast_engine_multi_consensus
        ForecastEngine.CALIBRATION -> R.string.forecast_engine_calibration
        ForecastEngine.SCENARIOS -> R.string.forecast_engine_scenarios
        ForecastEngine.ADAPTIVE -> R.string.forecast_engine_adaptive
    }
)

@Composable
private fun forecastEngineDescription(engine: ForecastEngine): String = stringResource(
    when (engine) {
        ForecastEngine.MULTI_CONSENSUS -> R.string.forecast_engine_multi_consensus_desc
        ForecastEngine.CALIBRATION -> R.string.forecast_engine_calibration_desc
        ForecastEngine.SCENARIOS -> R.string.forecast_engine_scenarios_desc
        ForecastEngine.ADAPTIVE -> R.string.forecast_engine_adaptive_desc
    }
)

@Composable
private fun RefreshIntervalSelector(
    selected: RefreshInterval,
    onSelect: (RefreshInterval) -> Unit
) {
    val options = listOf(
        RefreshInterval.MINUTES_15 to stringResource(R.string.refresh_interval_15_min),
        RefreshInterval.MINUTES_30 to stringResource(R.string.refresh_interval_30_min),
        RefreshInterval.HOUR_1 to stringResource(R.string.refresh_interval_1_hour),
        RefreshInterval.HOURS_3 to stringResource(R.string.refresh_interval_3_hours),
        RefreshInterval.HOURS_6 to stringResource(R.string.refresh_interval_6_hours),
        RefreshInterval.MANUAL to stringResource(R.string.refresh_interval_manual)
    )

    androidx.compose.foundation.layout.FlowRow(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (interval, label) ->
            ModernStateChip(
                selected = selected == interval,
                onClick = { onSelect(interval) },
                label = label,
                accent = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("$TAG_SETTINGS_REFRESH${interval.name}")
            )
        }
    }
}

internal const val TAG_SETTINGS_ROOT = "settings_root"
internal const val TAG_SETTINGS_BACK = "settings_back"
internal const val TAG_SETTINGS_DONATE = "settings_donate"
internal const val TAG_SETTINGS_BIAS_REFRESH = "settings_bias_refresh"
internal const val TAG_SETTINGS_MODEL = "settings_model_"
internal const val TAG_SETTINGS_SORT = "settings_sort_"
internal const val TAG_SETTINGS_THEME = "settings_theme_"
internal const val TAG_SETTINGS_LANGUAGE = "settings_language_"
internal const val TAG_SETTINGS_REFRESH = "settings_refresh_"
internal const val TAG_SETTINGS_ENGINE = "settings_engine_"

internal fun shouldRequestNotificationPermission(sdkInt: Int, permissionGranted: Boolean): Boolean =
    sdkInt >= Build.VERSION_CODES.TIRAMISU && !permissionGranted

internal fun modelSelectionCommitFeedback(
    result: ModelSelectionCommitResult
): AppToastEvent? = when (result) {
    ModelSelectionCommitResult.SAVED -> AppToastEvent.success(R.string.toast_models_updated)
    ModelSelectionCommitResult.SAVED_WIDGET_REFRESH_DELAYED ->
        AppToastEvent.warning(R.string.toast_widget_refresh_delayed)
    ModelSelectionCommitResult.UNCHANGED,
    ModelSelectionCommitResult.FAILED -> null
}

internal fun notificationPermissionFeedback(
    granted: Boolean,
    hadPendingEnable: Boolean
): AppToastEvent? = if (!granted && hadPendingEnable) {
    AppToastEvent.warning(R.string.toast_notifications_permission_denied)
} else {
    null
}

/** Vrai si les notifications sont autorisées (permission Android 13+ et réglage système). */
private fun Context.canPostNotifications(): Boolean {
    val permissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    return permissionGranted && NotificationManagerCompat.from(this).areNotificationsEnabled()
}

/** Ouvre la page système des notifications de l'application (Android 8+). */
private fun Context.openAppNotificationSettings(): Boolean = runCatching {
    startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}.isSuccess

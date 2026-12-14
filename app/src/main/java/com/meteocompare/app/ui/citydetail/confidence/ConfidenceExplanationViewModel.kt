package com.meteocompare.app.ui.citydetail.confidence

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meteocompare.app.R
import com.meteocompare.app.core.network.ApiResult
import com.meteocompare.app.core.network.toUserMessage
import com.meteocompare.app.core.util.runSuspendCatching
import com.meteocompare.app.di.DefaultDispatcher
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DayConfidence
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.ForecastEngine
import com.meteocompare.app.domain.usecase.ForecastEngineContextProvider
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.domain.util.dailyConvectivePotential
import com.meteocompare.app.domain.util.dailyAtmosphericMetrics
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.ui.citydetail.CloudLayerHour
import com.meteocompare.app.ui.citydetail.buildCloudLayersTimeline
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.SimplifiedTimelinePoint
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import java.time.Duration
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.repository.CityRepository
import com.meteocompare.app.domain.repository.ForecastRepository
import com.meteocompare.app.domain.repository.UserPreferencesRepository
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.ui.navigation.Destinations
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * État de l'écran "Pourquoi cette convergence ?".
 *
 * Même pattern que [com.meteocompare.app.ui.citydetail.CityDetailUiState] :
 * sealed interface car les trois cas (Loading, Loaded, Error) sont
 * mutuellement exclusifs et l'UI fait un `when` exhaustif dessus.
 */
internal sealed interface ConfidenceExplanationUiState {

    data object Loading : ConfidenceExplanationUiState

    /**
     * État succès complet.
     *
     * @property dayConfidence Agrégats déjà calculés (les % et spread visibles
     *           dans le résumé du jour) — on les ré-affiche tels quels pour
     *           assurer la cohérence entre les deux écrans.
     * @property variableBreakdowns Décomposition par variable de ce qu'a dit
     *           chaque modèle. C'est le cœur pédagogique de l'écran.
     * @property contributingModels Liste des modèles qui ont produit AU MOINS
     *           une valeur pour ce jour — utile pour la section éducative
     *           "Pourquoi les modèles diffèrent ?" qui n'a de sens que pour
     *           les modèles réellement utilisés ce jour-là.
     */
    data class Loaded(
        val city: City,
        val date: LocalDate,
        val dayConfidence: DayConfidence,
        val variableBreakdowns: List<VariableBreakdown>,
        val contributingModels: List<WeatherModel>,
        /** Condition actuelle de la ville, utilisee par le theme d'accent. */
        val currentCondition: WeatherCondition? = null,
        val engine: ForecastEngine = ForecastEngine.DEFAULT,
        val daily: SimplifiedTimelinePoint? = null,
        val hours: List<ExplanationHour> = emptyList(),
        val wetTypes: Map<WeatherModel, WeatherCondition> = emptyMap(),
        val nativeRainProbabilities: Map<WeatherModel, Int> = emptyMap(),
        val failedModels: List<WeatherModel> = emptyList(),
        val apparent: List<ApparentExplanation> = emptyList(),
        val cloudLayers: List<CloudLayerHour> = emptyList()
    ) : ConfidenceExplanationUiState

    data class Error(val message: String) : ConfidenceExplanationUiState
}

/**
 * Décomposition par variable : pour chaque modèle ayant produit une valeur
 * ce jour-là, on garde la valeur brute (à formatter dans l'UI).
 *
 * `kind` détermine la variable affichée et son unité dans l'UI ; on ne
 * stocke pas l'unité ici parce qu'elle est statique et déjà localisée
 * via les strings resources.
 */
data class VariableBreakdown(
    val kind: VariableKind,
    val perModel: List<ModelValue>
)

data class ModelValue(
    val model: WeatherModel,
    val value: Double
)

enum class VariableKind { TEMP_MAX, TEMP_MIN, PRECIPITATION, WIND_MAX, GUST_MAX }

internal data class ApparentExplanation(
    val minimum: Boolean,
    val models: List<ModelValue>,
    val consensus: ForecastConsensus.Continuous
)

internal data class ExplanationHour(
    val instant: Instant,
    val point: SimplifiedTimelinePoint?,
    val cloudAgreement: Int?
)

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class ConfidenceExplanationViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    savedStateHandle: SavedStateHandle,
    private val cityRepository: CityRepository,
    private val forecastRepository: ForecastRepository,
    private val userPreferences: UserPreferencesRepository,
    private val confidenceCalculator: ConfidenceCalculator,
    private val engineContextProvider: ForecastEngineContextProvider,
    @param:DefaultDispatcher private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: Clock = Clock.systemUTC()
) : ViewModel() {

    private val cityId: String = checkNotNull(
        savedStateHandle.get<String>(Destinations.CITY_DETAIL_ARG)
    )

    // Date passée en route comme ISO yyyy-MM-dd. Parsing en LocalDate au boot —
    // si la route a été manipulée à la main avec un format invalide, on bascule
    // sur Error plutôt que de crasher.
    private val targetDate: LocalDate? = runCatching {
        LocalDate.parse(checkNotNull(savedStateHandle.get<String>(Destinations.CONFIDENCE_DATE_ARG)))
    }.getOrNull()

    private val _state =
        MutableStateFlow<ConfidenceExplanationUiState>(ConfidenceExplanationUiState.Loading)
    internal val state: StateFlow<ConfidenceExplanationUiState> = _state.asStateFlow()

    private val resultMutex = Mutex()
    private var loadJob: Job? = null
    private var latestFetchedAt: Instant? = null
    private var latestModels: Set<WeatherModel> = emptySet()
    private var latestEngine: ForecastEngine? = null
    private var latestForecast: CityForecast? = null

    init {
        observeExternalForecastUpdates()
        load()
    }

    /** Relecture cache-aware silencieuse après une reprise de l'application. */
    fun refreshIfStale() = load()

    /** Met à jour l'explication déjà ouverte après un refresh Home/Détails. */
    private fun observeExternalForecastUpdates() {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            forecastRepository.observeForecastUpdates().collect { forecast ->
                val date = targetDate ?: return@collect
                if (forecast.city.id != cityId) return@collect
                runSuspendCatching {
                    applyResult(forecast.city, date, ApiResult.Success(forecast), engine = userPreferences.observeForecastEngine().first())
                }.onFailure { error ->
                    android.util.Log.w(
                        "MeteoCompare/Confidence",
                        "Unable to apply external forecast for city=$cityId",
                        error
                    )
                }
            }
        }
    }

    /**
     * Stratégie de chargement :
     *   1. Si la date est invalide → Error immédiat.
     *   2. Lookup de la ville dans les favoris (même contrat que [CityDetailViewModel]).
     *   3. On consomme le stream cache+fresh — première émission affiche tout
     *      ce qu'on a (souvent quasi instant grâce au cache), seconde émission
     *      raffraîchit avec les données réseau.
     *      On ne s'arrête PAS à la première : si seul le cache est dispo
     *      maintenant mais que le réseau arrive 2s plus tard avec un set de
     *      modèles plus complet, on veut basculer dessus.
     */
    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            runSuspendCatching {
                val date = targetDate ?: run {
                    _state.value = ConfidenceExplanationUiState.Error(
                        context.getString(R.string.confidence_explanation_invalid_date)
                    )
                    return@runSuspendCatching
                }
                val city = findCity() ?: run {
                    _state.value = ConfidenceExplanationUiState.Error(
                        context.getString(R.string.city_not_found_in_favorites)
                    )
                    return@runSuspendCatching
                }
                // Même contrat que Home, Détails et widgets. Si l'utilisateur
                // modifie les modèles ou la cadence pendant que cette destination
                // reste dans la back stack, l'explication se réaligne sans recréer
                // le ViewModel et sans fetch superflu pour une valeur identique.
                combine(
                    userPreferences.observeEnabledModels(),
                    userPreferences.observeRefreshInterval()
                ) { models, interval -> models to interval }
                    .distinctUntilChanged()
                    .flatMapLatest { (models, interval) ->
                        val maxCacheAgeMs = interval.maxCacheAgeMs
                        forecastRepository.getCityForecastStream(
                            city = city,
                            models = models,
                            maxCacheAgeMs = maxCacheAgeMs
                        ).map { result -> models.toSet() to result }
                    }
                    .combine(userPreferences.observeForecastEngine().distinctUntilChanged()) { (models, result), engine ->
                        Triple(models, result, engine)
                    }
                    .collect { (models, result, engine) ->
                        applyResult(city, date, result, expectedModels = models, engine = engine)
                    }
            }.onFailure { error ->
                android.util.Log.w(
                    "MeteoCompare/Confidence",
                    "Confidence forecast stream failed for city=$cityId",
                    error
                )
                if (_state.value !is ConfidenceExplanationUiState.Loaded) {
                    _state.value = ConfidenceExplanationUiState.Error(
                        error.toUserMessage(context)
                    )
                }
            }
        }
    }

    private suspend fun applyResult(
        city: City,
        date: LocalDate,
        result: ApiResult<CityForecast>,
        expectedModels: Set<WeatherModel>? = null,
        engine: ForecastEngine
    ) = resultMutex.withLock {
        when (result) {
            is ApiResult.Success -> {
                val incomingAt = result.data.fetchedAt
                val incomingModels = result.data.seriesByModel.keys + result.data.errors.keys
                val currentAt = latestFetchedAt
                val isOlder = currentAt != null &&
                    (incomingAt == null || incomingAt.isBefore(currentAt))
                val isModelSelectionTransition = expectedModels != null &&
                    latestModels != expectedModels
                val isSameVersion = currentAt != null &&
                    incomingAt == currentAt &&
                    incomingModels == latestModels && engine == latestEngine
                if (isSameVersion) return@withLock
                // An engine preference change must re-evaluate the newest accepted
                // snapshot, not restore an older cache emission after an external refresh.
                val accepted = if (isOlder && !isModelSelectionTransition) {
                    if (engine == latestEngine) return@withLock
                    latestForecast ?: return@withLock
                } else result.data
                val loaded = withContext(computationDispatcher) {
                    buildLoadedState(city, date, accepted, engine)
                }
                latestForecast = accepted
                latestFetchedAt = accepted.fetchedAt
                latestModels = accepted.seriesByModel.keys + accepted.errors.keys
                latestEngine = engine
                _state.value = loaded
            }
            is ApiResult.Error -> {
                // Si un cache ou un refresh précédent est déjà affiché, une
                // panne réseau ne détruit pas l'explication utile.
                val retained = latestForecast
                if (retained != null && latestEngine != engine) {
                    _state.value = withContext(computationDispatcher) { buildLoadedState(city, date, retained, engine) }
                    latestEngine = engine
                } else if (_state.value !is ConfidenceExplanationUiState.Loaded) {
                    _state.value = ConfidenceExplanationUiState.Error(result.message)
                }
            }
        }
    }

    private suspend fun buildLoadedState(
        city: City,
        date: LocalDate,
        forecast: CityForecast,
        engine: ForecastEngine
    ): ConfidenceExplanationUiState {
        val now = clock.instant()
        val engineContext = engineContextProvider.build(forecast, engine, now)
        val dayConfidence = confidenceCalculator.dayConfidence(forecast, date, engineContext)
        val zone = resolveZoneOrUtc(city.timezone)
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val hourCount = Duration.between(start, end).toHours().toInt()
        val daily = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, start, engineContext,
            dailyHorizonDays = 1, captureConditionVotes = true).firstOrNull { it.date == date }
            ?.copy(convectivePotential = forecast.dailyConvectivePotential(date, zone))
        val hourly = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, start, engineContext,
            hourlyHorizonHours = hourCount.coerceAtLeast(1)).associateBy { it.instant }
        // Calculator takes the first N *available* timestamps, not a local date.
        val horizon = forecast.seriesByModel.values.flatMap { it.hourly.timestamps }.distinct().size
        val cloud = confidenceCalculator.hourlyCloudConfidence(forecast, horizon, engineContext)
            .associateBy { it.timestamp }
        val hours = (0 until hourCount).map { offset ->
            val instant = start.plusSeconds(offset * 3600L)
            ExplanationHour(instant, hourly[instant], cloud[instant]?.percent)
        }
        val wetTypes = forecast.seriesByModel.mapNotNull { (model, series) ->
            val idx = series.daily.indexOfDate(date)
            WeatherCondition.fromWmoCode(series.daily.weatherCode.getOrNull(idx))?.takeIf {
                !it.isSky && it != WeatherCondition.FOG && it != WeatherCondition.UNKNOWN
            }?.let { model to it }
        }.toMap()
        val nativeRainProbabilities = forecast.seriesByModel.mapNotNull { (model, series) ->
            series.daily.precipitationProbabilityMax.getOrNull(series.daily.indexOfDate(date))
                ?.takeIf { it in 0..100 }?.let { model to it }
        }.toMap()
        // The Today Summary uses these same family-balanced felt-temperature
        // thresholds, independently of the seven-dimension daily score.
        val atmospheric = forecast.seriesByModel.mapValues { (_, series) -> series.dailyAtmosphericMetrics(date, zone) }
        val apparent = listOf(true, false).map { minimum ->
            val values = atmospheric.mapNotNull { (model, metrics) ->
                (if (minimum) metrics.apparentMinC else metrics.apparentMaxC)?.let { ModelValue(model, it) }
            }.sortedBy { it.model.resolutionKm }
            ApparentExplanation(minimum, values, ForecastConsensus.continuous(
                values.map { ForecastConsensus.Entry(it.model, it.value) }, tightStdDev = 0.5, wideStdDev = 3.0))
        }
        // The existing layer builder accepts at most 24 hours; split a 25-hour
        // civil day at its real UTC hour boundary, without losing the repeated hour.
        val layers = (0 until hourCount step 24).flatMap { offset ->
            buildCloudLayersTimeline(forecast, start.plusSeconds(offset * 3600L), minOf(24, hourCount - offset))
        }
        val breakdowns = buildBreakdowns(forecast, date)
        // Modèles "contributeurs" = ceux qui apparaissent dans AU MOINS une
        // breakdown. distinct() préserve l'ordre d'apparition, puis on
        // trie par résolution (du plus fin au plus grossier) — c'est l'ordre
        // pertinent pour la section éducative qui parle de résolution.
        val contributing = breakdowns
            .flatMap { it.perModel.map { mv -> mv.model } }
            .plus(wetTypes.keys)
            .plus(nativeRainProbabilities.keys)
            .plus(forecast.seriesByModel.filterValues { series -> series.hourly.timestamps.any { it >= start && it < end } }.keys)
            .distinct()
            .sortedBy { it.resolutionKm }

        return ConfidenceExplanationUiState.Loaded(
            city = city,
            date = date,
            dayConfidence = dayConfidence,
            variableBreakdowns = breakdowns,
            contributingModels = contributing,
            currentCondition = confidenceCalculator.currentWeatherCondition(
                forecast = forecast,
                now = now
            ),
            engine = engine,
            daily = daily,
            hours = hours,
            wetTypes = wetTypes,
            nativeRainProbabilities = nativeRainProbabilities,
            failedModels = forecast.errors.keys.sortedBy { it.displayName },
            apparent = apparent,
            cloudLayers = layers
        )
    }

    /**
     * Extrait les valeurs par modèle pour chaque variable, pour la date demandée.
     *
     * Les cinq mesures natives sont triées par résolution, sauf les cumuls
     * de pluie (ordre croissant pour distinguer les scénarios secs et humides).
     */
    private fun buildBreakdowns(
        forecast: CityForecast,
        date: LocalDate
    ): List<VariableBreakdown> {
        // Précalcul : (model, série, index-du-jour) pour les modèles qui
        // couvrent la date. Évite de re-faire `dates.indexOf(date)` 4 fois.
        data class ModelAt(
            val model: WeatherModel,
            val idx: Int,
            val series: ForecastSeries
        )

        val modelsAtDate: List<ModelAt> = forecast.seriesByModel.mapNotNull { (model, series) ->
            val idx = series.daily.indexOfDate(date)
            if (idx >= 0) ModelAt(model, idx, series) else null
        }

        val result = mutableListOf<VariableBreakdown>()

        fun collect(extract: (ModelAt) -> Double?): List<ModelValue> =
            modelsAtDate.mapNotNull { ma ->
                extract(ma)?.takeIf(Double::isFinite)?.let { ModelValue(ma.model, it) }
            }.sortedBy { it.model.resolutionKm }

        collect { it.series.daily.tempMax.getOrNull(it.idx) }
            .takeIf { it.isNotEmpty() }
            ?.let { result += VariableBreakdown(VariableKind.TEMP_MAX, it) }

        collect { it.series.daily.tempMin.getOrNull(it.idx) }
            .takeIf { it.isNotEmpty() }
            ?.let { result += VariableBreakdown(VariableKind.TEMP_MIN, it) }

        // Pluie : on garde les 0 mm car ils sont eux-mêmes une information
        // ("ce modèle dit qu'il ne pleut pas"). Tri par valeur croissante :
        // les modèles "secs" se regroupent en haut, les "pluvieux" en bas —
        // visuellement on voit immédiatement s'il y a un désaccord.
        val precip = modelsAtDate.mapNotNull { ma ->
            ma.series.daily.precipitationSum.getOrNull(ma.idx)?.takeIf { it.isFinite() && it >= 0 }?.let {
                ModelValue(ma.model, it)
            }
        }.sortedBy { it.value }
        if (precip.isNotEmpty()) {
            result += VariableBreakdown(VariableKind.PRECIPITATION, precip)
        }

        collect { it.series.daily.windSpeedMax.getOrNull(it.idx) }
            .takeIf { it.isNotEmpty() }
            ?.let { result += VariableBreakdown(VariableKind.WIND_MAX, it) }

        collect { it.series.daily.windGustsMax.getOrNull(it.idx) }
            .takeIf { it.isNotEmpty() }
            ?.let { result += VariableBreakdown(VariableKind.GUST_MAX, it) }

        return result
    }

    private suspend fun findCity(): City? =
        cityRepository.observeFavorites().first().firstOrNull { it.id == cityId }
}

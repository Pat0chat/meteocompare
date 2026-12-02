package com.meteocompare.app.ui.graphicview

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
import com.meteocompare.app.domain.model.UvForecast
import com.meteocompare.app.domain.model.ForecastDisplayHorizon
import com.meteocompare.app.domain.model.VigilanceForecast
import com.meteocompare.app.domain.repository.CityRepository
import com.meteocompare.app.domain.repository.ForecastRepository
import com.meteocompare.app.domain.repository.UserPreferencesRepository
import com.meteocompare.app.domain.repository.VigilanceRepository
import com.meteocompare.app.domain.repository.UvIndexRepository
import com.meteocompare.app.domain.usecase.ForecastEngineContextProvider
import com.meteocompare.app.domain.util.HourlySampling
import com.meteocompare.app.domain.util.forecastSolarWindow
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.SimplifiedTimelinePoint
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import com.meteocompare.app.ui.citydetail.resolveCityZone
import com.meteocompare.app.ui.citydetail.withUvIndex
import com.meteocompare.app.ui.navigation.Destinations
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class GraphicSolarWindow(
    val sunrise: Instant?,
    val sunset: Instant?
)

internal data class GraphicModelValue(
    val modelName: String,
    val temperatureC: Double?,
    val precipitationMm: Double?,
    val precipitationProbabilityPercent: Int?,
    val windKmh: Double?,
    val windGustKmh: Double?,
    val windDirectionDeg: Int?,
    val humidityPercent: Int? = null,
    val dewPointC: Double? = null,
    val cloudPercent: Int? = null,
    val cloudLowPercent: Int? = null,
    val cloudMidPercent: Int? = null,
    val cloudHighPercent: Int? = null,
    val pressureHpa: Double? = null,
    val apparentTemperatureC: Double? = null
)

internal sealed interface GraphicForecastUiState {
    data object Loading : GraphicForecastUiState

    data class Loaded(
        val city: City,
        val points: List<SimplifiedTimelinePoint>,
        val solarByDate: Map<LocalDate, GraphicSolarWindow>,
        val modelValuesByInstant: Map<Instant, List<GraphicModelValue>>,
        val vigilance: VigilanceForecast? = null,
        val calculatedAt: Instant,
        val vigilanceLoading: Boolean = false
    ) : GraphicForecastUiState

    data class Error(val message: String) : GraphicForecastUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class GraphicForecastViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val cityRepository: CityRepository,
    private val forecastRepository: ForecastRepository,
    private val vigilanceRepository: VigilanceRepository,
    private val preferences: UserPreferencesRepository,
    private val contextProvider: ForecastEngineContextProvider,
    private val clock: Clock,
    @param:ApplicationContext private val appContext: Context,
    @param:DefaultDispatcher private val computationDispatcher: CoroutineDispatcher,
    private val uvIndexRepository: UvIndexRepository
) : ViewModel() {
    private val cityId: String = checkNotNull(savedStateHandle[Destinations.CITY_DETAIL_ARG])
    private val _state = MutableStateFlow<GraphicForecastUiState>(GraphicForecastUiState.Loading)
    internal val state: StateFlow<GraphicForecastUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var vigilanceJob: Job? = null
    private var latestVigilance: VigilanceForecast? = null
    private var vigilanceLoading = false
    private var latestUv: UvForecast? = null
    private var uvCityId: String? = null
    private var uvJob: Job? = null

    init {
        load()
    }

    fun retry() = load(showLoading = true, forceRefresh = true)

    /** Relit d'abord le cache au retour au premier plan et ne masque pas le contenu courant. */
    fun refreshIfStale() = load(showLoading = false)

    private fun load(showLoading: Boolean = true, forceRefresh: Boolean = false) {
        loadJob?.cancel()
        vigilanceJob?.cancel()
        if (showLoading || _state.value !is GraphicForecastUiState.Loaded) {
            _state.value = GraphicForecastUiState.Loading
        }

        loadJob = viewModelScope.launch {
            try {
                val city = cityRepository.observeFavorites().first().firstOrNull { it.id == cityId }
                if (city == null) {
                    _state.value = GraphicForecastUiState.Error(
                        appContext.getString(R.string.city_not_found_in_favorites)
                    )
                    return@launch
                }

                launchVigilance(city)
                refreshUvIfStale(city)

                var forceNextRequest = forceRefresh
                combine(
                    preferences.observeEnabledModels(),
                    preferences.observeRefreshInterval()
                ) { models, interval -> models to interval.maxCacheAgeMs }
                    .distinctUntilChanged()
                    .flatMapLatest { (models, maxCacheAgeMs) ->
                        // Un réessai force uniquement sa première requête ; les
                        // changements de préférences suivants respectent le cache.
                        val refreshNow = forceNextRequest
                        forceNextRequest = false
                        // Le repository vérifie aussi l'horizon : un cache de
                        // dix jours est complété à onze jours pour couvrir 240 h.
                        // Une reprise réutilise ensuite ce cache tant qu'il est frais.
                        forecastRepository.getCityForecastStream(
                            city = city,
                            models = models,
                            forecastDays = GRAPHIC_REQUEST_DAYS,
                            forceRefresh = refreshNow,
                            maxCacheAgeMs = maxCacheAgeMs
                        )
                    }
                    .combine(preferences.observeForecastEngine()) { result, engine -> result to engine }
                    .collect { (result, engine) ->
                        when (result) {
                            is ApiResult.Success -> {
                                val now = clock.instant()
                                val loaded = withContext(computationDispatcher) {
                                    val engineContext = contextProvider.build(result.data, engine, now)
                                    buildLoadedState(
                                        forecast = result.data,
                                        now = now,
                                        engineContext = engineContext,
                                        vigilance = null
                                    )
                                }
                                // A vigilance response may arrive during computation. Publish the
                                // newest state on Main, not the earlier snapshot.
                                _state.value = loaded.copy(vigilance = latestVigilance, vigilanceLoading = vigilanceLoading)
                            }

                            is ApiResult.Error -> if (_state.value !is GraphicForecastUiState.Loaded) {
                                _state.value = GraphicForecastUiState.Error(result.message)
                            }
                        }
                    }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                android.util.Log.w(
                    "MeteoCompare/GraphicForecast",
                    "Graphic forecast stream failed for city=$cityId",
                    error
                )
                if (_state.value !is GraphicForecastUiState.Loaded) {
                    _state.value = GraphicForecastUiState.Error(error.toUserMessage(appContext))
                }
            }
        }
    }

    private fun refreshUvIfStale(city: City) {
        if (uvJob?.isActive == true && uvCityId == city.id) return
        uvCityId = city.id
        uvJob = viewModelScope.launch {
            val uv = runSuspendCatching { uvIndexRepository.get(city) }.getOrNull()
            if (uv != null && uvCityId == city.id) {
                latestUv = uv
                _state.update { current ->
                    if (current is GraphicForecastUiState.Loaded && current.city.id == city.id) {
                        current.copy(points = current.points.withUvIndex(uv))
                    } else current
                }
            }
        }
    }

    private fun launchVigilance(city: City) {
        latestVigilance = null
        vigilanceLoading = city.isFrenchLocation
        _state.update { current ->
            if (current is GraphicForecastUiState.Loaded && current.city.id == city.id) {
                current.copy(vigilance = null, vigilanceLoading = vigilanceLoading)
            } else current
        }
        if (!city.isFrenchLocation) return
        vigilanceJob = viewModelScope.launch {
            val result = runSuspendCatching {
                vigilanceRepository.getVigilance(
                    city = city,
                    includeCoast = city.marineEnabled,
                    forceRefresh = false
                )
            }.onFailure { error ->
                android.util.Log.w("MeteoCompare/GraphicForecast", "Unable to load vigilance for city=$cityId", error)
            }.getOrNull()
            latestVigilance = if (result is ApiResult.Success) result.data else null
            vigilanceLoading = false
            _state.update { current ->
                if (current is GraphicForecastUiState.Loaded && current.city.id == city.id) {
                    current.copy(vigilance = latestVigilance, vigilanceLoading = false)
                } else current
            }
        }
    }

    private fun buildLoadedState(
        forecast: CityForecast,
        now: Instant,
        engineContext: com.meteocompare.app.domain.model.ForecastEngineContext,
        vigilance: VigilanceForecast?
    ): GraphicForecastUiState.Loaded {
        val points = buildSimplifiedTimeline(
            forecast = forecast,
            mode = DisplayMode.HOURLY,
            now = now,
            engineContext = engineContext,
            hourlyHorizonHours = GRAPHIC_HORIZON_HOURS
        ).take(GRAPHIC_HORIZON_HOURS).withUvIndex(latestUv)

        return GraphicForecastUiState.Loaded(
            city = forecast.city,
            points = points,
            solarByDate = buildSolarWindows(forecast, points),
            modelValuesByInstant = buildModelValues(forecast, points),
            vigilance = vigilance,
            calculatedAt = now
        )
    }

    private fun buildSolarWindows(
        forecast: CityForecast,
        points: List<SimplifiedTimelinePoint>
    ): Map<LocalDate, GraphicSolarWindow> {
        val zone = resolveCityZone(forecast.city.timezone)
        val dates = points.mapNotNull { it.instant?.atZone(zone)?.toLocalDate() }.distinct()
        return dates.associateWith { date ->
            val window = forecastSolarWindow(forecast, date)
            GraphicSolarWindow(window.sunrise, window.sunset)
        }
    }

    private fun buildModelValues(
        forecast: CityForecast,
        points: List<SimplifiedTimelinePoint>
    ): Map<Instant, List<GraphicModelValue>> {
        // L'ordre d'affichage des modèles est stable pour toutes les heures :
        // le trier une fois évite jusqu'à 240 petits tris lors du chargement.
        val orderedSeries = forecast.seriesByModel.entries.sortedBy { it.key.displayName }
        val indexes = orderedSeries.associate { (model, series) ->
            model to series.hourly.timestamps.withIndex().associate { (index, timestamp) ->
                timestamp to index
            }
        }

        return buildMap(points.size) {
            points.forEach pointLoop@ { point ->
                val instant = point.instant ?: return@pointLoop
                val rows = buildList(orderedSeries.size) {
                    orderedSeries.forEach modelLoop@ { (model, series) ->
                        val index = indexes[model]?.get(instant) ?: return@modelLoop
                        val temperature = series.hourly.temperature2m.getOrNull(index)
                        val humidity = series.hourly.relativeHumidity2m.getOrNull(index)
                        val dewPoint = series.hourly.dewPoint2m.getOrNull(index)
                        val apparent = series.hourly.apparentTemperature.getOrNull(index)
                        val cloud = series.hourly.cloudCover.getOrNull(index)
                        val cloudLow = series.hourly.cloudCoverLow.getOrNull(index)
                        val cloudMid = series.hourly.cloudCoverMid.getOrNull(index)
                        val cloudHigh = series.hourly.cloudCoverHigh.getOrNull(index)
                        val pressure = series.hourly.pressureMsl.getOrNull(index)
                        val slotPrecipitation = HourlySampling.precipitationForSlot(series.hourly, index)
                        val precipitation = slotPrecipitation.amountMm
                        val probability = slotPrecipitation.probabilityPercent
                        val wind = series.hourly.windSpeed10m.getOrNull(index)
                        val gust = HourlySampling.gustForSlot(series.hourly, index)
                        val direction = series.hourly.windDirection10m.getOrNull(index)
                        if (temperature == null && precipitation == null && probability == null &&
                            wind == null && gust == null && direction == null &&
                            humidity == null && dewPoint == null && cloud == null &&
                            cloudLow == null && cloudMid == null && cloudHigh == null &&
                            pressure == null && apparent == null
                        ) return@modelLoop
                        add(
                            GraphicModelValue(
                                modelName = model.displayName,
                                temperatureC = temperature,
                                precipitationMm = precipitation,
                                precipitationProbabilityPercent = probability,
                                windKmh = wind,
                                windGustKmh = gust,
                                windDirectionDeg = direction,
                                humidityPercent = humidity,
                                dewPointC = dewPoint,
                                cloudPercent = cloud,
                                cloudLowPercent = cloudLow,
                                cloudMidPercent = cloudMid,
                                cloudHighPercent = cloudHigh,
                                pressureHpa = pressure,
                                apparentTemperatureC = apparent
                            )
                        )
                    }
                }
                put(instant, rows)
            }
        }
    }

    private companion object {
        const val GRAPHIC_HORIZON_HOURS = ForecastDisplayHorizon.GRAPHIC_HOURS
        const val GRAPHIC_REQUEST_DAYS = ForecastDisplayHorizon.GRAPHIC_REQUEST_DAYS
    }
}

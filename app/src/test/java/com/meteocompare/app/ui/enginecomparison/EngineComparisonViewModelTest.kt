package com.meteocompare.app.ui.enginecomparison

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import com.meteocompare.app.core.network.ApiResult
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.ForecastEngine
import com.meteocompare.app.domain.model.ForecastDisplayHorizon
import com.meteocompare.app.domain.model.ForecastEngineContext
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.RefreshInterval
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.repository.CityRepository
import com.meteocompare.app.domain.repository.ForecastRepository
import com.meteocompare.app.domain.repository.UserPreferencesRepository
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.domain.usecase.EngineComparisonBuilder
import com.meteocompare.app.domain.usecase.EqualWeighting
import com.meteocompare.app.domain.usecase.ForecastEngineContextProvider
import com.meteocompare.app.testutil.MutableClock
import com.meteocompare.app.ui.components.AppToastType
import com.meteocompare.app.ui.navigation.Destinations
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EngineComparisonViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val createdViewModels = mutableListOf<EngineComparisonViewModel>()
    private val now = Instant.parse("2026-08-23T05:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val city = City(
        id = "paris",
        name = "Paris",
        country = "France",
        latitude = 48.8566,
        longitude = 2.3522,
        timezone = "Europe/Paris"
    )
    private val modelsFlow = MutableStateFlow(WeatherModel.MVP_SELECTION)
    private val intervalFlow = MutableStateFlow(RefreshInterval.DEFAULT)
    private val engineFlow = MutableStateFlow(ForecastEngine.MULTI_CONSENSUS)
    private val forecast = buildForecast()

    private val cityRepository: CityRepository = mockk(relaxed = true) {
        every { observeFavorites() } returns flowOf(listOf(city))
    }
    private val forecastRepository: ForecastRepository = mockk(relaxed = true) {
        every { getCityForecastStream(city, any(), any(), any(), any()) } returns
            flowOf(ApiResult.Success(forecast))
    }
    private val preferences: UserPreferencesRepository = mockk(relaxed = true) {
        every { observeEnabledModels() } returns modelsFlow
        every { observeRefreshInterval() } returns intervalFlow
        every { observeForecastEngine() } returns engineFlow
    }
    private val contextProvider: ForecastEngineContextProvider = mockk(relaxed = true) {
        coEvery { build(forecast, ForecastEngine.ADAPTIVE, any()) } returns
            ForecastEngineContext(engine = ForecastEngine.ADAPTIVE)
    }
    private val appContext: Context = mockk(relaxed = true)
    private val builder = EngineComparisonBuilder(ConfidenceCalculator(EqualWeighting()))

    private fun createViewModel(
        savedStateHandle: SavedStateHandle,
        cityRepository: CityRepository,
        forecastRepository: ForecastRepository,
        preferences: UserPreferencesRepository,
        contextProvider: ForecastEngineContextProvider,
        comparisonBuilder: EngineComparisonBuilder,
        clock: Clock,
        appContext: Context
    ): EngineComparisonViewModel = EngineComparisonViewModel(
        savedStateHandle = savedStateHandle,
        cityRepository = cityRepository,
        forecastRepository = forecastRepository,
        preferences = preferences,
        contextProvider = contextProvider,
        comparisonBuilder = comparisonBuilder,
        clock = clock,
        appContext = appContext,
        computationDispatcher = dispatcher,
        historicalEngineRecorder = io.mockk.mockk(relaxed = true)
    ).also(createdViewModels::add)

    /**
     * Le ticker minute du ViewModel partage le scheduler virtuel de runTest.
     * Annuler toutes les instances avant le nettoyage empêche le ticker infini
     * de reprogrammer indéfiniment une nouvelle tâche différée.
     */
    private fun runViewModelTest(testBody: suspend TestScope.() -> Unit) =
        runTest(dispatcher) {
            try {
                testBody()
            } finally {
                createdViewModels.forEach { it.viewModelScope.cancel() }
                createdViewModels.clear()
            }
        }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        modelsFlow.value = WeatherModel.MVP_SELECTION
        intervalFlow.value = RefreshInterval.DEFAULT
        engineFlow.value = ForecastEngine.MULTI_CONSENSUS
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `missing favorite exposes localized error without opening forecast stream`() = runViewModelTest {
        every { cityRepository.observeFavorites() } returns flowOf(emptyList())
        every { appContext.getString(com.meteocompare.app.R.string.city_not_found_in_favorites) } returns "City missing"

        val viewModel = createViewModel(
            savedStateHandle = SavedStateHandle(mapOf(Destinations.CITY_DETAIL_ARG to city.id)),
            cityRepository = cityRepository,
            forecastRepository = forecastRepository,
            preferences = preferences,
            contextProvider = contextProvider,
            comparisonBuilder = builder,
            clock = clock,
            appContext = appContext
        )

        viewModel.state.test {
            var state = awaitItem()
            while (state is EngineComparisonUiState.Loading) state = awaitItem()
            assertEquals(EngineComparisonUiState.Error("City missing"), state)
            verify(exactly = 0) {
                forecastRepository.getCityForecastStream(any(), any(), any(), any(), any())
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `unexpected forecast failure reaches a terminal localized error`() = runViewModelTest {
        every {
            forecastRepository.getCityForecastStream(city, any(), any(), any(), any())
        } returns flow { throw IllegalStateException("room unavailable") }
        every { appContext.getString(com.meteocompare.app.R.string.error_unknown) } returns
            "Unexpected error"

        val viewModel = createViewModel(
            savedStateHandle = SavedStateHandle(mapOf(Destinations.CITY_DETAIL_ARG to city.id)),
            cityRepository = cityRepository,
            forecastRepository = forecastRepository,
            preferences = preferences,
            contextProvider = contextProvider,
            comparisonBuilder = builder,
            clock = clock,
            appContext = appContext
        )

        viewModel.state.test {
            var state = awaitItem()
            while (state is EngineComparisonUiState.Loading) state = awaitItem()
            assertEquals(EngineComparisonUiState.Error("Unexpected error"), state)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `changing selected engine only updates highlight without reopening forecast stream`() =
        runViewModelTest {
            val viewModel = createViewModel(
                savedStateHandle = SavedStateHandle(mapOf(Destinations.CITY_DETAIL_ARG to city.id)),
                cityRepository = cityRepository,
                forecastRepository = forecastRepository,
                preferences = preferences,
                contextProvider = contextProvider,
                comparisonBuilder = builder,
                clock = clock,
                appContext = appContext
            )

            viewModel.state.test {
                var loaded = awaitItem()
                while (loaded !is EngineComparisonUiState.Loaded) loaded = awaitItem()
                assertEquals(ForecastEngine.MULTI_CONSENSUS, loaded.selectedEngine)
                assertEquals(10, loaded.days.size)
                verify(exactly = 1) {
                    forecastRepository.getCityForecastStream(
                        city = city,
                        models = any(),
                        forecastDays = 11,
                        forceRefresh = false,
                        maxCacheAgeMs = RefreshInterval.DEFAULT.millis
                    )
                }

                engineFlow.value = ForecastEngine.CALIBRATION
                var updated = awaitItem()
                while (updated !is EngineComparisonUiState.Loaded ||
                    updated.selectedEngine != ForecastEngine.CALIBRATION
                ) {
                    updated = awaitItem()
                }

                assertEquals(ForecastEngine.CALIBRATION, updated.selectedEngine)
                assertEquals(loaded.days, updated.days)
                verify(exactly = 1) {
                    forecastRepository.getCityForecastStream(city, any(), any(), any(), any())
                }
            }
        }

    @Test
    fun `resume silently reopens the cache aware comparison stream`() = runViewModelTest {
        val refreshed = forecast.copy(city = city.copy(name = "Paris actualisé"))
        var calls = 0
        every {
            forecastRepository.getCityForecastStream(city, any(), any(), any(), any())
        } answers {
            calls += 1
            flowOf(ApiResult.Success(if (calls == 1) forecast else refreshed))
        }
        coEvery { contextProvider.build(any(), ForecastEngine.ADAPTIVE, any()) } returns
            ForecastEngineContext(engine = ForecastEngine.ADAPTIVE)

        val viewModel = createViewModel(
            savedStateHandle = SavedStateHandle(mapOf(Destinations.CITY_DETAIL_ARG to city.id)),
            cityRepository = cityRepository,
            forecastRepository = forecastRepository,
            preferences = preferences,
            contextProvider = contextProvider,
            comparisonBuilder = builder,
            clock = clock,
            appContext = appContext
        )
        assertEquals("Paris", (viewModel.state.value as EngineComparisonUiState.Loaded).cityName)

        viewModel.refreshIfStale()

        assertEquals(
            "Paris actualisé",
            (viewModel.state.value as EngineComparisonUiState.Loaded).cityName
        )
        verify(exactly = 2) {
            forecastRepository.getCityForecastStream(city, any(), any(), any(), any())
        }
    }

    @Test
    fun `retry successful emits a global success toast`() = runViewModelTest {
        val viewModel = createViewModel(
            savedStateHandle = SavedStateHandle(mapOf(Destinations.CITY_DETAIL_ARG to city.id)),
            cityRepository = cityRepository,
            forecastRepository = forecastRepository,
            preferences = preferences,
            contextProvider = contextProvider,
            comparisonBuilder = builder,
            clock = clock,
            appContext = appContext
        )

        viewModel.feedback.test {
            viewModel.retry()

            val event = awaitItem()
            assertEquals(AppToastType.SUCCESS, event.type)
            assertEquals(com.meteocompare.app.R.string.refresh_success, event.messageRes)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `comparison drops the previous local day at midnight without network refresh`() =
        runViewModelTest {
            val mutableClock = MutableClock(Instant.parse("2026-08-23T21:59:30Z"))
            val viewModel = createViewModel(
                savedStateHandle = SavedStateHandle(mapOf(Destinations.CITY_DETAIL_ARG to city.id)),
                cityRepository = cityRepository,
                forecastRepository = forecastRepository,
                preferences = preferences,
                contextProvider = contextProvider,
                comparisonBuilder = builder,
                clock = mutableClock,
                appContext = appContext
            )

            viewModel.state.test {
                var loaded = awaitItem()
                while (loaded !is EngineComparisonUiState.Loaded) loaded = awaitItem()
                assertEquals(LocalDate.of(2026, 8, 23), loaded.days.first().date)

                mutableClock.currentInstant = Instant.parse("2026-08-23T22:00:00Z")
                advanceTimeBy(30_000L)
                runCurrent()

                var shifted = awaitItem()
                while (shifted !is EngineComparisonUiState.Loaded ||
                    shifted.days.firstOrNull()?.date != LocalDate.of(2026, 8, 24)
                ) {
                    shifted = awaitItem()
                }
                assertEquals(ForecastDisplayHorizon.DAYS - 1, shifted.days.size)
                assertEquals(LocalDate.of(2026, 9, 1), shifted.days.last().date)
                verify(exactly = 1) {
                    forecastRepository.getCityForecastStream(city, any(), any(), any(), any())
                }
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun buildForecast(): CityForecast {
        val dates = List(10) { LocalDate.of(2026, 8, 23).plusDays(it.toLong()) }
        val values = linkedMapOf(
            WeatherModel.GFS to 20.0,
            WeatherModel.ECMWF to 21.0,
            WeatherModel.ARPEGE_EUROPE to 22.0,
            WeatherModel.UKMO_GLOBAL to 23.0
        )
        return CityForecast(
            city = city,
            seriesByModel = values.mapValues { (model, base) ->
                ForecastSeries(
                    model = model,
                    hourly = HourlyForecast(emptyList(), emptyList(), emptyList(), emptyList()),
                    daily = DailyForecast(
                        dates = dates,
                        tempMax = dates.map { base },
                        tempMin = dates.map { base - 8.0 },
                        precipitationSum = dates.map { 2.0 },
                        windSpeedMax = dates.map { 20.0 },
                        precipitationProbabilityMax = dates.map { 60 },
                        windGustsMax = dates.map { 35.0 }
                    )
                )
            }
        )
    }
}

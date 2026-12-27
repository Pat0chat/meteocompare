package com.meteocompare.app.ui.citylist

import android.content.Context
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import com.meteocompare.app.core.network.ApiResult
import com.meteocompare.app.core.network.NetworkMonitor
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.ForecastEngine
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.MarineForecast
import com.meteocompare.app.domain.model.NotificationSettings
import com.meteocompare.app.domain.model.RefreshInterval
import com.meteocompare.app.domain.model.UvForecast
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.repository.CityRepository
import com.meteocompare.app.domain.repository.ForecastRepository
import com.meteocompare.app.domain.repository.MarineRepository
import com.meteocompare.app.domain.repository.UvIndexRepository
import com.meteocompare.app.domain.repository.UserPreferencesRepository
import com.meteocompare.app.domain.repository.VigilanceRepository
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.domain.usecase.EqualWeighting
import com.meteocompare.app.domain.usecase.ForecastEngineContextProvider
import com.meteocompare.app.notification.WeatherNotificationScheduler
import com.meteocompare.app.testutil.MutableClock
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tests de [CityListViewModel].
 *
 * Deux pièges majeurs à gérer dans ces tests :
 *
 *   1. **StateFlow conflation sous UnconfinedTestDispatcher** : tout s'exécute
 *      synchronement, donc quand on `set favoritesFlow.value = [paris]`, la
 *      VM lance immédiatement `getCityForecastStream`, qui émet
 *      immédiatement le résultat, qui update `forecastsById` immédiatement.
 *      Au moment où le subscriber observe `uiState`, il a déjà l'état final.
 *      Les states intermédiaires (`Loading`) sont conflatés.
 *      → On utilise une boucle "await jusqu'à atteindre l'état recherché"
 *        plutôt qu'un `awaitItem()` strict par étape.
 *
 *   2. **`stateIn(WhileSubscribed)` + `.value`** : sans subscriber actif,
 *      `uiState.value` peut encore exposer `initialValue`. Les actions métier
 *      ne doivent donc jamais l'utiliser comme source de vérité ; le refresh
 *      global s'appuie sur l'index eager des favoris.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CityListViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val createdViewModels = mutableListOf<CityListViewModel>()
    private val testNow = Instant.parse("2026-06-28T12:00:00Z")
    private val testClock = Clock.fixed(testNow, ZoneOffset.UTC)

    private val paris = City("1", "Paris", country = "France", latitude = 48.85, longitude = 2.35)
    private val lyon = City("2", "Lyon", country = "France", latitude = 45.75, longitude = 4.85)

    private val favoritesFlow = MutableStateFlow<List<City>>(emptyList())
    private val modelsFlow = MutableStateFlow(WeatherModel.MVP_SELECTION)
    private val refreshIntervalFlow = MutableStateFlow(RefreshInterval.DEFAULT)
    private val forecastEngineFlow = MutableStateFlow(ForecastEngine.DEFAULT)
    private val homeExpandedPreference = MutableStateFlow<String?>(null)
    private val forecastUpdates = MutableSharedFlow<CityForecast>(extraBufferCapacity = 4)
    private val onlineFlow = MutableStateFlow(true)
    private val notificationSettingsFlow = MutableStateFlow(NotificationSettings())
    private val appContext: Context = mockk(relaxed = true)

    private val startupCityPreference = MutableStateFlow<String?>(null)

    private val cityRepo: CityRepository = mockk(relaxed = true) {
        coEvery { observeFavorites() } returns favoritesFlow
        every { observeStartupCityId() } returns startupCityPreference
    }
    private val forecastRepo: ForecastRepository = mockk(relaxed = true)
    private val marineRepo: MarineRepository = mockk(relaxed = true)
    private val uvRepo: UvIndexRepository = mockk(relaxed = true)
    private val vigilanceRepo: VigilanceRepository = mockk(relaxed = true) {
        coEvery { getVigilance(any(), any(), any()) } returns ApiResult.Success(null)
    }
    private val networkMonitor: NetworkMonitor = mockk(relaxed = true) {
        every { isOnline() } answers { onlineFlow.value }
        every { observeOnline() } returns onlineFlow
    }
    private val prefs: UserPreferencesRepository = mockk(relaxed = true) {
        coEvery { observeEnabledModels() } returns modelsFlow
        // observeRefreshInterval() est utilisé par le combine dans l'init du
        // ViewModel. Sans ce stub, MockK relaxed retourne un flow VIDE et le
        // combine à 3 sources ne s'active jamais → aucun stream forecast n'est
        // lancé et les tests Turbine timeout à 3s. Un flow avec DEFAULT (HOUR_1)
        // reproduit le comportement historique — les tests attendent que le
        // stream soit lancé et émette, ce qui suppose que le combine amont ait
        // reçu une valeur pour chaque source.
        coEvery { observeRefreshInterval() } returns refreshIntervalFlow
        every { observeForecastEngine() } returns forecastEngineFlow
        every { observeHomeExpandedCityId() } returns homeExpandedPreference
        coEvery { setHomeExpandedCityId(any()) } coAnswers {
            homeExpandedPreference.value = firstArg()
        }
        every { observeNotificationSettings() } returns notificationSettingsFlow
        coEvery { updateNotificationSettings(any()) } answers {
            val transform = firstArg<(NotificationSettings) -> NotificationSettings>()
            transform(notificationSettingsFlow.value).also { notificationSettingsFlow.value = it }
        }
    }
    private val calculator = ConfidenceCalculator(EqualWeighting())
    private val engineContextProvider = ForecastEngineContextProvider(mockk(relaxed = true))

    private lateinit var viewModel: CityListViewModel

    private fun createViewModel(
        cityRepository: CityRepository = cityRepo,
        forecastRepository: ForecastRepository = forecastRepo,
        marineRepository: MarineRepository = marineRepo,
        vigilanceRepository: VigilanceRepository = vigilanceRepo,
        networkMonitor: NetworkMonitor = this.networkMonitor,
        confidenceCalculator: ConfidenceCalculator = calculator,
        userPreferences: UserPreferencesRepository = prefs,
        clock: Clock = testClock,
        computationDispatcher: CoroutineDispatcher = dispatcher,
        engineContextProvider: ForecastEngineContextProvider = this.engineContextProvider,
        uvIndexRepository: UvIndexRepository = uvRepo
    ): CityListViewModel = CityListViewModel(
        appContext = appContext,
        cityRepository = cityRepository,
        forecastRepository = forecastRepository,
        marineRepository = marineRepository,
        vigilanceRepository = vigilanceRepository,
        networkMonitor = networkMonitor,
        confidenceCalculator = confidenceCalculator,
        userPreferences = userPreferences,
        clock = clock,
        computationDispatcher = computationDispatcher,
        engineContextProvider = engineContextProvider,
        uvIndexRepository = uvIndexRepository,
        historicalWeatherRepository = dagger.Lazy { io.mockk.mockk { coEvery { cachedExport(any()) } returns null } }
    ).also(createdViewModels::add)

    /**
     * Le ticker minute du ViewModel utilise Dispatchers.Main et partage donc
     * le scheduler virtuel de runTest. Tous les ViewModels doivent être annulés
     * avant le nettoyage de runTest, sinon chaque tick en programme un autre et
     * le scheduler n'atteint jamais l'état idle.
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
        mockkObject(WeatherNotificationScheduler)
        every { WeatherNotificationScheduler.reschedule(any(), any(), any()) } returns Unit
        favoritesFlow.value = emptyList()
        startupCityPreference.value = null
        notificationSettingsFlow.value = NotificationSettings()
        modelsFlow.value = WeatherModel.MVP_SELECTION
        refreshIntervalFlow.value = RefreshInterval.DEFAULT
        forecastEngineFlow.value = ForecastEngine.DEFAULT
        homeExpandedPreference.value = null
        onlineFlow.value = true
        // Par défaut, getCityForecastStream renvoie un flow qui reste en cours.
        // Les tests qui veulent un résultat spécifique l'overrident AVANT
        // d'instancier la VM (sinon l'init de syncStreams capture l'ancien stub).
        //
        // NB : la signature a maintenant 5 paramètres (city, models, forecastDays,
        // forceRefresh, maxCacheAgeMs). MockK match sur le nombre exact d'args,
        // donc les 5 any() sont nécessaires — 4 renverrait "no answer found".
        coEvery {
            forecastRepo.getCityForecastStream(any(), any(), any(), any(), any())
        } returns flow {
            /* ne rien émettre, ne pas terminer */
        }
        // A relaxed nullable-return mock manufactures a UvForecast rather than null.
        // Tests not concerned with UV should not receive asynchronous fake UV updates.
        coEvery { uvRepo.get(any()) } returns null
        every { forecastRepo.observeForecastUpdates() } returns forecastUpdates
        viewModel = createViewModel()
    }

    @After
    fun tearDown() {
        unmockkObject(WeatherNotificationScheduler)
        Dispatchers.resetMain()
    }

    @Test
    fun `startup city follows stored selection and menu actions persist the explicit state`() = runViewModelTest {
        viewModel.startupCityId.test {
            assertEquals(null, awaitItem())
            startupCityPreference.value = paris.id
            assertEquals(paris.id, awaitItem())
            viewModel.onStartupCityToggled(lyon.id, true)
            runCurrent()
            coVerify { cityRepo.setStartupCity(lyon.id, true) }
            startupCityPreference.value = lyon.id
            assertEquals(lyon.id, awaitItem())
            viewModel.onStartupCityToggled(lyon.id, false)
            runCurrent()
            coVerify { cityRepo.setStartupCity(lyon.id, false) }
            startupCityPreference.value = null
            assertEquals(null, awaitItem())
        }
    }

    @Test
    fun `home restores saved expansion rather than choosing last favorite`() = runViewModelTest {
        // Simuler un vrai lancement : les deux données sont déjà persistées
        // avant la création du ViewModel.
        viewModel.viewModelScope.cancel()
        homeExpandedPreference.value = paris.id
        favoritesFlow.value = listOf(paris, lyon)
        val restarted = createViewModel()
        runCurrent()

        assertTrue(restarted.homeExpansion.value.isReady)
        assertEquals(paris.id, restarted.homeExpansion.value.expandedCityId)
    }

    @Test
    fun `home waits for stored preference before choosing a card`() = runViewModelTest {
        viewModel.viewModelScope.cancel()
        favoritesFlow.value = listOf(paris, lyon)
        val restorationGate = CompletableDeferred<Unit>()
        every { prefs.observeHomeExpandedCityId() } returns flow {
            restorationGate.await()
            emit(paris.id)
        }
        val restarted = createViewModel()
        runCurrent()
        assertFalse(restarted.homeExpansion.value.isReady)

        restorationGate.complete(Unit)
        runCurrent()
        assertEquals(paris.id, restarted.homeExpansion.value.expandedCityId)
    }

    @Test
    fun `home saves manual selection and restores it after restart`() = runViewModelTest {
        favoritesFlow.value = listOf(paris, lyon)
        runCurrent()
        assertEquals(lyon.id, viewModel.homeExpansion.value.expandedCityId)
        viewModel.onHomeCityExpanded(paris.id)
        runCurrent()
        assertEquals(paris.id, homeExpandedPreference.value)

        viewModel.viewModelScope.cancel()
        val restarted = createViewModel()
        runCurrent()
        assertEquals(paris.id, restarted.homeExpansion.value.expandedCityId)
    }

    @Test
    fun `home selects new favorites and falls back when expanded city is removed`() = runViewModelTest {
        favoritesFlow.value = listOf(paris)
        runCurrent()
        assertEquals(paris.id, viewModel.homeExpansion.value.expandedCityId)

        favoritesFlow.value = listOf(paris, lyon)
        runCurrent()
        assertEquals(lyon.id, viewModel.homeExpansion.value.expandedCityId)
        assertEquals(lyon.id, homeExpandedPreference.value)

        // Supprimer la carte ouverte choisit une ville encore présente.
        favoritesFlow.value = listOf(paris)
        runCurrent()
        assertEquals(paris.id, viewModel.homeExpansion.value.expandedCityId)
        assertEquals(paris.id, homeExpandedPreference.value)

        favoritesFlow.value = emptyList()
        runCurrent()
        assertNull(viewModel.homeExpansion.value.expandedCityId)
        viewModel.onHomeCityExpanded(lyon.id) // une ville absente ne peut pas être sauvée
        assertEquals(paris.id, homeExpandedPreference.value)
    }

    @Test
    fun `home uses last favorite if saved city no longer exists`() = runViewModelTest {
        viewModel.viewModelScope.cancel()
        homeExpandedPreference.value = "deleted"
        favoritesFlow.value = listOf(paris, lyon)
        val restarted = createViewModel()
        runCurrent()
        assertEquals(lyon.id, restarted.homeExpansion.value.expandedCityId)
        assertEquals(lyon.id, homeExpandedPreference.value)
    }

    @Test
    fun `uv lookup follows coordinates rather than the favorite display name`() = runViewModelTest {
        favoritesFlow.value = listOf(paris)
        runCurrent()
        coVerify(exactly = 1) { uvRepo.get(paris) }

        // Rename: identical UV location, so don't perform a new lookup.
        val renamed = paris.copy(name = "Paris Centre")
        favoritesFlow.value = listOf(renamed)
        runCurrent()
        coVerify(exactly = 1) { uvRepo.get(any()) }

        // Same ID, new coordinates: the old UV forecast must be invalidated.
        val relocated = renamed.copy(latitude = 48.88)
        favoritesFlow.value = listOf(relocated)
        runCurrent()
        coVerify(exactly = 1) { uvRepo.get(relocated) }
        coVerify(exactly = 2) { uvRepo.get(any()) }
    }

    @Test
    fun `pending uv from an old location cannot overwrite the new favorite`() = runViewModelTest {
        val moved = paris.copy(latitude = 48.88)
        val oldUv = UvForecast(mapOf(testNow to 2.0), emptyMap())
        val newUv = UvForecast(mapOf(testNow to 7.0), emptyMap())
        val oldRequest = CompletableDeferred<UvForecast?>()
        coEvery { uvRepo.get(paris) } coAnswers { oldRequest.await() }
        coEvery { uvRepo.get(moved) } returns newUv
        backgroundScope.launch { viewModel.uiState.collect {} }

        favoritesFlow.value = listOf(paris)
        runCurrent()
        favoritesFlow.value = listOf(moved)
        runCurrent()
        assertEquals(newUv, viewModel.uiState.value.items.single().uvForecast)

        oldRequest.complete(oldUv)
        runCurrent()
        assertEquals(newUv, viewModel.uiState.value.items.single().uvForecast)
    }

    // ──────────────── uiState ────────────────

    @Test
    fun `uiState - vide initialement quand pas de favoris`() = runViewModelTest {
        viewModel.uiState.test {
            val initial = awaitItem()
            assertTrue(initial.isEmpty)
            assertEquals(false, initial.isRefreshing)
        }
    }

    @Test
    fun `uiState - expose le mode hors connexion en temps reel`() = runViewModelTest {
        viewModel.uiState.test {
            assertTrue(awaitItem().isOnline)
            onlineFlow.value = false
            var state = awaitItem()
            while (state.isOnline) state = awaitItem()
            assertEquals(false, state.isOnline)
        }
    }

    @Test
    fun `uiState - liste les favoris en Loading tant que pas de forecast`() = runViewModelTest {
        viewModel.uiState.test {
            awaitItem() // état initial vide
            favoritesFlow.value = listOf(paris, lyon)

            // Avec le mock par défaut (stream qui ne termine pas), on doit voir
            // les villes en Loading. Loop pour atteindre l'état avec 2 items.
            var state = awaitItem()
            while (state.items.size < 2) state = awaitItem()
            assertEquals(2, state.items.size)
            assertTrue(state.items.all { it.forecast is ForecastState.Loading })
        }
    }

    @Test
    fun `uiState - UV may arrive while forecast remains Loading`() = runViewModelTest {
        val pendingUv = CompletableDeferred<UvForecast?>()
        val uv = UvForecast(mapOf(testNow to 3.0), emptyMap())
        coEvery { uvRepo.get(paris) } coAnswers { pendingUv.await() }
        viewModel.uiState.test {
            assertTrue(awaitItem().isEmpty)
            favoritesFlow.value = listOf(paris)
            var state = awaitItem()
            while (state.items.isEmpty()) state = awaitItem()
            assertTrue(state.items.single().forecast is ForecastState.Loading)
            assertNull(state.items.single().uvForecast)
            pendingUv.complete(uv)
            do { state = awaitItem() } while (state.items.single().uvForecast == null)
            assertEquals(uv, state.items.single().uvForecast)
            assertTrue(state.items.single().forecast is ForecastState.Loading)
            runCurrent()
            expectNoEvents()
        }
    }

    @Test
    fun `uiState - quand le forecast arrive en succès, passe en Loaded`() = runViewModelTest {
        // ⚠ Stub AVANT de réinstancier la VM : sinon l'init de syncStreams
        // capture l'ancien stub (hanging flow) au moment du combine initial.
        val forecast = buildForecast(paris, dailyMaxTemp = 22.0)
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Success(forecast))

        // Nouvelle VM qui capturera le bon stub
        val vm = createViewModel()

        vm.uiState.test {
            awaitItem() // initial vide
            favoritesFlow.value = listOf(paris)

            // Loading intermédiaire conflaté → on loop jusqu'à Loaded.
            var state = awaitItem()
            while (state.items.firstOrNull()?.forecast !is ForecastState.Loaded) {
                state = awaitItem()
            }
            val card = state.items.first()
            assertEquals(paris.id, card.city.id)
        }
    }

    @Test
    fun `forecast export retains source and cancel permits another export without refresh`() = runViewModelTest {
        val forecast = buildForecast(paris, dailyMaxTemp = 22.0)
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Success(forecast))
        assertNull(viewModel.prepareForecastExport(paris.id))
        viewModel.uiState.test {
            awaitItem()
            favoritesFlow.value = listOf(paris)
            var state = awaitItem()
            while (state.items.firstOrNull()?.forecast !is ForecastState.Loaded) state = awaitItem()
            val loaded = state.items.first().forecast as ForecastState.Loaded
            assertEquals(forecast, loaded.exportSnapshot?.forecast)
            assertEquals(ForecastEngine.DEFAULT, loaded.exportSnapshot?.engineContext?.engine)
            val fileName = requireNotNull(viewModel.prepareForecastExport(paris.id))
            assertTrue(fileName.startsWith("meteocompare-Paris-"))
            assertNull(viewModel.prepareForecastExport(paris.id))
            viewModel.completeForecastExport(null)
            assertEquals(fileName, viewModel.prepareForecastExport(paris.id))
            viewModel.onForecastExportPickerError()
            assertEquals(fileName, viewModel.prepareForecastExport(paris.id))
            viewModel.completeForecastExport(null)
            coVerify(exactly = 1) {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            }
            coVerify(exactly = 0) { forecastRepo.refreshCityForecast(any(), any(), any()) }
        }
    }

    @Test
    fun `changement de moteur recalcule la CityCard sans refetch`() = runViewModelTest {
        val forecast = buildScenarioForecast(paris)
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Success(forecast))

        // Réutiliser la VM créée dans setUp : en instancier une seconde laisserait
        // deux collecteurs actifs sur favoritesFlow et doublerait artificiellement
        // l'appel au repository, ce qui invaliderait précisément le coVerify
        // « sans refetch » que ce test cherche à protéger.
        viewModel.uiState.test {
            awaitItem()
            favoritesFlow.value = listOf(paris)
            var loadedState = awaitItem()
            while (loadedState.items.firstOrNull()?.forecast !is ForecastState.Loaded) loadedState = awaitItem()
            val before = (loadedState.items.first().forecast as ForecastState.Loaded).currentTemp

            coVerify(exactly = 1) {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            }
            forecastEngineFlow.value = ForecastEngine.SCENARIOS

            var updated = awaitItem()
            while ((updated.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.currentTemp == before) {
                updated = awaitItem()
            }
            val after = (updated.items.first().forecast as ForecastState.Loaded).currentTemp
            assertNotEquals(before, after)
            coVerify(exactly = 1) {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            }
        }
    }

    @Test
    fun `calcul moteur ancien ne peut pas ecraser un refresh plus recent`() = runViewModelTest {
        val initialAt = Instant.parse("2026-06-28T10:00:00Z")
        val refreshedAt = Instant.parse("2026-06-28T10:05:00Z")
        val initial = buildForecast(paris, dailyMaxTemp = 22.0).copy(fetchedAt = initialAt)
        val refreshed = buildForecast(paris, dailyMaxTemp = 30.0).copy(fetchedAt = refreshedAt)
        val queuedComputation = ReorderingDispatcher()
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Success(initial))

        val vm = createViewModel(computationDispatcher = queuedComputation)
        backgroundScope.launch { vm.uiState.collect {} }
        favoritesFlow.value = listOf(paris)
        assertEquals(1, queuedComputation.size)
        queuedComputation.runFirst()
        runCurrent()
        vm.uiState.first {
            (it.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.fetchedAt == initialAt
        }

        // Le recalcul de l'ancien forecast est suspendu sur le dispatcher.
        forecastEngineFlow.value = ForecastEngine.SCENARIOS
        assertEquals(1, queuedComputation.size)

        // Un refresh plus récent commence puis son calcul est exécuté en
        // premier. Le vieux calcul termine ensuite, dans l'ordre défavorable.
        forecastUpdates.emit(refreshed)
        runCurrent()
        assertEquals(2, queuedComputation.size)
        queuedComputation.runLast()
        runCurrent()
        queuedComputation.runFirst()
        runCurrent()

        val loaded = vm.uiState.value.items.single().forecast as ForecastState.Loaded
        assertEquals(refreshedAt, loaded.fetchedAt)
        assertEquals(28.0, loaded.currentTemp ?: Double.NaN, 0.001)
    }

    @Test
    fun `uiState - error path conserve la ville dans la liste avec ForecastState Error`() =
        runViewModelTest {
            coEvery {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            } returns flowOf(ApiResult.Error(RuntimeException("net"), "Pas de connexion"))

            val vm = createViewModel()

            vm.uiState.test {
                awaitItem()
                favoritesFlow.value = listOf(paris)
                var state = awaitItem()
                while (state.items.firstOrNull()?.forecast !is ForecastState.Error) {
                    state = awaitItem()
                }
                assertEquals("Pas de connexion",
                    (state.items.first().forecast as ForecastState.Error).message)
            }
        }

    @Test
    fun `uiState - unexpected stream failure never leaves the card loading`() =
        runViewModelTest {
            coEvery {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            } returns flow { throw IllegalStateException("room unavailable") }

            val vm = createViewModel()

            vm.uiState.test {
                awaitItem()
                favoritesFlow.value = listOf(paris)
                var state = awaitItem()
                while (state.items.firstOrNull()?.forecast !is ForecastState.Error) {
                    state = awaitItem()
                }
                assertEquals(
                    com.meteocompare.app.R.string.error_unknown,
                    (state.items.single().forecast as ForecastState.Error).messageRes
                )
            }
        }

    // ──────────────── Refresh ────────────────

    @Test
    fun `refresh externe - met à jour le timestamp de la CityCard sans nouveau fetch`() =
        runViewModelTest {
            val initialAt = Instant.parse("2026-06-28T10:00:00Z")
            val refreshedAt = Instant.parse("2026-06-28T10:05:00Z")
            val initial = buildForecast(paris, dailyMaxTemp = 22.0).copy(fetchedAt = initialAt)
            val refreshed = buildForecast(paris, dailyMaxTemp = 24.0).copy(fetchedAt = refreshedAt)

            coEvery {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            } returns flowOf(ApiResult.Success(initial))

            val vm = createViewModel()

            vm.uiState.test {
                awaitItem()
                favoritesFlow.value = listOf(paris)

                var state = awaitItem()
                while ((state.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.fetchedAt != initialAt) {
                    state = awaitItem()
                }

                // Ignore les appels d'initialisation des deux ViewModels présents
                // dans cette classe. À partir d'ici, on vérifie uniquement que
                // l'événement partagé ne relance aucun stream réseau.
                clearMocks(forecastRepo, answers = false, recordedCalls = true)

                forecastUpdates.emit(refreshed)

                var updated = awaitItem()
                while ((updated.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.fetchedAt != refreshedAt) {
                    updated = awaitItem()
                }
                val loaded = updated.items.first().forecast as ForecastState.Loaded
                assertEquals(refreshedAt, loaded.fetchedAt)
                assertEquals(22.0, loaded.currentTemp ?: Double.NaN, 0.001)
            }

            coVerify(exactly = 0) {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            }
        }

    @Test
    fun `refresh externe - accepte un jeu de modèles différent avec le même timestamp`() =
        runViewModelTest {
            val fetchedAt = Instant.parse("2026-06-28T10:05:00Z")
            val initial = buildForecast(
                paris,
                dailyMaxTemp = 22.0,
                model = WeatherModel.AROME_FRANCE_HD
            ).copy(fetchedAt = fetchedAt)
            val refreshed = buildForecast(
                paris,
                dailyMaxTemp = 30.0,
                model = WeatherModel.GFS
            ).copy(fetchedAt = fetchedAt)

            coEvery {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            } returns flowOf(ApiResult.Success(initial))

            val vm = createViewModel()

            vm.uiState.test {
                awaitItem()
                favoritesFlow.value = listOf(paris)

                var state = awaitItem()
                while ((state.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.sourceModels !=
                    setOf(WeatherModel.AROME_FRANCE_HD)
                ) {
                    state = awaitItem()
                }

                clearMocks(forecastRepo, answers = false, recordedCalls = true)
                forecastUpdates.emit(refreshed)

                var updated = awaitItem()
                while ((updated.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.sourceModels !=
                    setOf(WeatherModel.GFS)
                ) {
                    updated = awaitItem()
                }

                val loaded = updated.items.first().forecast as ForecastState.Loaded
                assertEquals(fetchedAt, loaded.fetchedAt)
                assertEquals(28.0, loaded.currentTemp ?: Double.NaN, 0.001)
            }

            coVerify(exactly = 0) {
                forecastRepo.getCityForecastStream(any(), any(), any(), any(), any())
            }
        }

    @Test
    fun `changement de modeles accepte le cache selectionne meme sil est plus ancien`() =
        runViewModelTest {
            val initialAt = Instant.parse("2026-06-28T10:05:00Z")
            val selectedCacheAt = Instant.parse("2026-06-28T10:00:00Z")
            modelsFlow.value = listOf(WeatherModel.AROME_FRANCE_HD)
            coEvery {
                forecastRepo.getCityForecastStream(
                    eq(paris), eq(listOf(WeatherModel.AROME_FRANCE_HD)), any(), any(), any()
                )
            } returns flowOf(
                ApiResult.Success(
                    buildForecast(paris, 22.0, WeatherModel.AROME_FRANCE_HD)
                        .copy(fetchedAt = initialAt)
                )
            )
            coEvery {
                forecastRepo.getCityForecastStream(
                    eq(paris), eq(listOf(WeatherModel.GFS)), any(), any(), any()
                )
            } returns flowOf(
                ApiResult.Success(
                    buildForecast(paris, 30.0, WeatherModel.GFS)
                        .copy(fetchedAt = selectedCacheAt)
                )
            )

            backgroundScope.launch { viewModel.uiState.collect {} }
            favoritesFlow.value = listOf(paris)
            viewModel.uiState.first {
                (it.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.sourceModels ==
                    setOf(WeatherModel.AROME_FRANCE_HD)
            }

            modelsFlow.value = listOf(WeatherModel.GFS)

            val updated = viewModel.uiState.first {
                (it.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.sourceModels ==
                    setOf(WeatherModel.GFS)
            }
            val loaded = updated.items.single().forecast as ForecastState.Loaded
            assertEquals(selectedCacheAt, loaded.fetchedAt)
            assertEquals(28.0, loaded.currentTemp ?: Double.NaN, 0.001)
        }

    @Test
    fun `retour au premier plan relit le cache et applique une prevision plus recente sans refresh force`() =
        runViewModelTest {
            val initialAt = Instant.parse("2026-06-28T10:00:00Z")
            val cachedAt = Instant.parse("2026-06-28T10:15:00Z")
            val initial = buildForecast(paris, dailyMaxTemp = 22.0).copy(fetchedAt = initialAt)
            val cached = buildForecast(paris, dailyMaxTemp = 28.0).copy(fetchedAt = cachedAt)
            var streamCallCount = 0

            coEvery {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            } answers {
                streamCallCount += 1
                flowOf(ApiResult.Success(if (streamCallCount == 1) initial else cached))
            }

            backgroundScope.launch { viewModel.uiState.collect {} }
            favoritesFlow.value = listOf(paris)
            viewModel.uiState.first {
                (it.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.fetchedAt == initialAt
            }

            viewModel.refreshIfStale()

            val updated = viewModel.uiState.first {
                (it.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.fetchedAt == cachedAt
            }
            val loaded = updated.items.single().forecast as ForecastState.Loaded
            assertEquals(26.0, loaded.currentTemp ?: Double.NaN, 0.001)
            coVerify(exactly = 2) {
                forecastRepo.getCityForecastStream(
                    eq(paris),
                    any(),
                    any(),
                    eq(false),
                    eq(RefreshInterval.DEFAULT.millis)
                )
            }
            coVerify(exactly = 0) {
                forecastRepo.refreshCityForecast(any(), any(), any())
            }
        }

    @Test
    fun `retour au premier plan respecte le mode manuel et ne force pas le reseau`() =
        runViewModelTest {
            refreshIntervalFlow.value = RefreshInterval.MANUAL
            coEvery {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            } returns flowOf(ApiResult.Success(buildForecast(paris, dailyMaxTemp = 22.0)))

            backgroundScope.launch { viewModel.uiState.collect {} }
            favoritesFlow.value = listOf(paris)
            viewModel.uiState.first { it.items.firstOrNull()?.forecast is ForecastState.Loaded }
            clearMocks(forecastRepo, answers = false, recordedCalls = true)

            viewModel.refreshIfStale()
            runCurrent()

            coVerify(exactly = 1) {
                forecastRepo.getCityForecastStream(
                    eq(paris),
                    any(),
                    any(),
                    eq(false),
                    eq(Long.MAX_VALUE)
                )
            }
            coVerify(exactly = 0) {
                forecastRepo.refreshCityForecast(any(), any(), any())
            }
        }

    @Test
    fun `retour au premier plan revalide la vigilance apres un premier job termine`() =
        runViewModelTest {
            favoritesFlow.value = listOf(paris)
            runCurrent()

            coVerify(exactly = 1) {
                vigilanceRepo.getVigilance(eq(paris), eq(false), eq(false))
            }

            viewModel.refreshIfStale()
            runCurrent()

            // Le repository applique sa TTL d'une heure. Le ViewModel doit
            // toutefois lui redonner la main à chaque reprise au lieu de
            // mémoriser à vie le Job déjà terminé.
            coVerify(exactly = 2) {
                vigilanceRepo.getVigilance(eq(paris), eq(false), eq(false))
            }
        }

    @Test
    fun `manual alert appears at stale threshold without fetching and follows preference`() = runViewModelTest {
        viewModel.viewModelScope.cancel()
        val clock = MutableClock(testNow)
        val almostStale = buildForecast(paris, 22.0).copy(fetchedAt = testNow.minusSeconds(86_400L - 60L))
        coEvery { forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any()) } returns
            flowOf(ApiResult.Success(almostStale))
        refreshIntervalFlow.value = RefreshInterval.MANUAL
        favoritesFlow.value = listOf(paris)
        val vm = createViewModel(clock = clock)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.manualRefreshNeeded.collect {} }
        runCurrent()
        assertFalse(vm.manualRefreshNeeded.value)
        clock.currentInstant = testNow.plusSeconds(60)
        advanceTimeBy(60_000)
        runCurrent()
        assertTrue(vm.manualRefreshNeeded.value)
        coVerify(exactly = 0) { forecastRepo.refreshStaleCityForecast(any(), any(), any()) }
        refreshIntervalFlow.value = RefreshInterval.HOUR_1
        runCurrent()
        assertFalse(vm.manualRefreshNeeded.value)
        vm.onRefreshStaleCities()
        runCurrent()
        coVerify(exactly = 0) { forecastRepo.refreshStaleCityForecast(any(), any(), any()) }
        refreshIntervalFlow.value = RefreshInterval.MANUAL
        runCurrent()
        assertTrue(vm.manualRefreshNeeded.value)
        favoritesFlow.value = emptyList()
        runCurrent()
        assertFalse(vm.manualRefreshNeeded.value)
    }

    @Test
    fun `manual alert refreshes only stale cities and shares the pull refresh job`() = runViewModelTest {
        viewModel.viewModelScope.cancel()
        val stale = buildForecast(paris, 22.0).copy(fetchedAt = testNow.minusSeconds(86_400))
        val fresh = buildForecast(lyon, 20.0).copy(fetchedAt = testNow)
        coEvery { forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any()) } returns
            flowOf(ApiResult.Success(stale))
        coEvery { forecastRepo.getCityForecastStream(eq(lyon), any(), any(), any(), any()) } returns
            flowOf(ApiResult.Success(fresh))
        val pending = CompletableDeferred<Unit>()
        coEvery { forecastRepo.refreshStaleCityForecast(eq(paris), any(), any()) } coAnswers {
            pending.await()
            ApiResult.Success(stale.copy(fetchedAt = testNow))
        }
        refreshIntervalFlow.value = RefreshInterval.MANUAL
        favoritesFlow.value = listOf(paris, lyon)
        val vm = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.manualRefreshNeeded.collect {} }
        runCurrent()
        assertTrue(vm.manualRefreshNeeded.value)
        vm.onRefreshStaleCities()
        runCurrent()
        vm.onRefreshStaleCities()
        vm.onRefreshAll()
        runCurrent()
        coVerify(exactly = 1) { forecastRepo.refreshStaleCityForecast(eq(paris), any(), any()) }
        coVerify(exactly = 0) { forecastRepo.refreshStaleCityForecast(eq(lyon), any(), any()) }
        coVerify(exactly = 0) { forecastRepo.refreshCityForecast(any(), any(), any()) }
        pending.complete(Unit)
        runCurrent()
        assertFalse(vm.manualRefreshNeeded.value)
        vm.onRefreshStaleCities()
        runCurrent()
        coVerify(exactly = 1) { forecastRepo.refreshStaleCityForecast(eq(paris), any(), any()) }
    }

    @Test
    fun `manual alert cannot refresh in automatic mode or for unknown age`() = runViewModelTest {
        viewModel.viewModelScope.cancel()
        val unknown = buildForecast(paris, 22.0)
        coEvery { forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any()) } returns
            flowOf(ApiResult.Success(unknown))
        favoritesFlow.value = listOf(paris)
        val vm = createViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.manualRefreshNeeded.collect {} }
        runCurrent()
        vm.onRefreshStaleCities()
        runCurrent()
        assertFalse(vm.manualRefreshNeeded.value)
        refreshIntervalFlow.value = RefreshInterval.MANUAL
        runCurrent()
        vm.onRefreshStaleCities()
        runCurrent()
        assertFalse(vm.manualRefreshNeeded.value)
        coVerify(exactly = 0) { forecastRepo.refreshStaleCityForecast(any(), any(), any()) }
    }

    @Test
    fun `refresh global utilise les favoris meme sans subscriber uiState`() = runViewModelTest {
        val forecast = buildForecast(paris, dailyMaxTemp = 22.0)
        coEvery { forecastRepo.refreshCityForecast(eq(paris), any(), any()) } returns
            ApiResult.Success(forecast)

        favoritesFlow.value = listOf(paris)
        runCurrent()
        viewModel.onRefreshAll()
        runCurrent()

        coVerify(exactly = 1) { forecastRepo.refreshCityForecast(eq(paris), any(), any()) }
    }

    @Test
    fun `ajouter un favori ne relance pas le stream fini des villes deja initialisees`() =
        runViewModelTest {
            coEvery {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            } returns flowOf(ApiResult.Success(buildForecast(paris, dailyMaxTemp = 22.0)))
            coEvery {
                forecastRepo.getCityForecastStream(eq(lyon), any(), any(), any(), any())
            } returns flowOf(ApiResult.Success(buildForecast(lyon, dailyMaxTemp = 20.0)))

            // Utilise l'instance créée par setUp. Créer une seconde VM ici
            // abonnerait deux collecteurs au même favoritesFlow et lancerait
            // légitimement deux streams pour la nouvelle ville.
            val vm = viewModel
            backgroundScope.launch { vm.uiState.collect {} }
            favoritesFlow.value = listOf(paris)
            vm.uiState.first { it.items.firstOrNull()?.forecast is ForecastState.Loaded }

            clearMocks(forecastRepo, answers = false, recordedCalls = true)
            favoritesFlow.value = listOf(paris, lyon)
            vm.uiState.first { state ->
                state.items.size == 2 && state.items.all { it.forecast is ForecastState.Loaded }
            }

            coVerify(exactly = 0) {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            }
            coVerify(exactly = 1) {
                forecastRepo.getCityForecastStream(eq(lyon), any(), any(), any(), any())
            }
        }

    @Test
    fun `refresh global en erreur conserve la derniere carte chargee`() = runViewModelTest {
        val initialAt = Instant.parse("2026-06-28T10:00:00Z")
        val initial = buildForecast(paris, dailyMaxTemp = 22.0).copy(fetchedAt = initialAt)
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Success(initial))
        coEvery {
            forecastRepo.refreshCityForecast(eq(paris), any(), any())
        } returns ApiResult.Error(RuntimeException("offline"), "Pas de connexion")

        val vm = createViewModel()
        backgroundScope.launch { vm.uiState.collect {} }
        favoritesFlow.value = listOf(paris)
        vm.uiState.first {
            (it.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.fetchedAt == initialAt
        }

        vm.onRefreshAll()

        val after = vm.uiState.value.items.single().forecast
        assertTrue(after is ForecastState.Loaded)
        assertEquals(initialAt, (after as ForecastState.Loaded).fetchedAt)
    }

    @Test
    fun `onRefreshAll - termine avec isRefreshing à false et appelle refresh pour chaque favori`() =
        runViewModelTest {
            // Subscribe BEFORE setting favorites pour que uiState.value soit fiable.
            backgroundScope.launch { viewModel.uiState.collect {} }
            favoritesFlow.value = listOf(paris, lyon)
            // Attend que uiState reflète bien les 2 villes (combine émet)
            viewModel.uiState.first { it.items.size == 2 }

            coEvery { forecastRepo.refreshCityForecast(any(), any(), any()) } returns
                ApiResult.Success(buildForecast(paris, dailyMaxTemp = 20.0))

            viewModel.onRefreshAll()

            // isRefreshing : on ne peut PAS observer le transient `true` car
            // le mock refreshCityForecast retourne sans suspendre — toute la
            // coroutine s'exécute synchronement et StateFlow conflate. On vérifie
            // donc juste l'état final (le bloc finally remet à false).
            assertEquals(false, viewModel.uiState.value.isRefreshing)

            // Et chaque favori a bien été refreshé
            coVerify { forecastRepo.refreshCityForecast(eq(paris), any(), any()) }
            coVerify { forecastRepo.refreshCityForecast(eq(lyon), any(), any()) }
        }

    @Test
    fun `onRefreshAll - vigilance failure does not turn weather success into failure`() =
        runViewModelTest {
            favoritesFlow.value = listOf(paris)
            runCurrent()
            coEvery { forecastRepo.refreshCityForecast(eq(paris), any(), any()) } returns
                ApiResult.Success(buildForecast(paris, dailyMaxTemp = 20.0))
            coEvery { vigilanceRepo.getVigilance(eq(paris), any(), eq(true)) } throws
                IllegalStateException("vigilance unavailable")

            viewModel.actionFeedback.test {
                viewModel.onRefreshAll()

                assertEquals(
                    com.meteocompare.app.R.string.toast_refresh_all_success,
                    awaitItem().messageRes
                )
            }
        }

    // ──────────────── Retry ────────────────

    @Test
    fun `onRetry - applique le résultat du refresh sur la ville`() = runViewModelTest {
        // Initial : Error pour paris
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Error(RuntimeException(), "boom"))
        // Retry : refreshCityForecast renvoie succès
        val freshForecast = buildForecast(paris, dailyMaxTemp = 25.0)
        coEvery {
            forecastRepo.refreshCityForecast(eq(paris), any(), any())
        } returns ApiResult.Success(freshForecast)

        val vm = createViewModel()

        vm.uiState.test {
            awaitItem() // initial vide
            favoritesFlow.value = listOf(paris)

            // Atteindre l'état Error
            var state = awaitItem()
            while (state.items.firstOrNull()?.forecast !is ForecastState.Error) state = awaitItem()

            vm.onRetry(paris)

            // Atteindre l'état Loaded (transition Loading intermédiaire conflatée)
            var final = awaitItem()
            while (final.items.firstOrNull()?.forecast !is ForecastState.Loaded) {
                final = awaitItem()
            }
            assertTrue(final.items.first().forecast is ForecastState.Loaded)
        }
    }

    @Test
    fun `changing refresh interval restarts streams with the new cache policy`() = runViewModelTest {
        favoritesFlow.value = listOf(paris)

        coVerify(atLeast = 1) {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), eq(RefreshInterval.DEFAULT.millis))
        }

        refreshIntervalFlow.value = RefreshInterval.HOURS_3

        coVerify(atLeast = 1) {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), eq(RefreshInterval.HOURS_3.millis))
        }
    }

    // ──────────────── Add city / search ────────────────

    @Test
    fun `onAddCity - persiste dans le repo et reset le query`() = runViewModelTest {
        viewModel.onSearchQueryChanged("Par")
        viewModel.onAddCity(paris)

        coVerify { cityRepo.addFavorite(paris) }

        viewModel.addCityState.test {
            assertEquals("", awaitItem().query)
        }
    }

    @Test
    fun `onAddCity - verifie immediatement la vigilance pour une ville francaise`() = runViewModelTest {
        val frenchCity = paris.copy(countryCode = "FR", departmentCode = "75")

        viewModel.onAddCity(frenchCity)
        runCurrent()

        coVerify(exactly = 1) {
            vigilanceRepo.getVigilance(eq(frenchCity), eq(false), eq(true))
        }
    }

    @Test
    fun `onAddCity - ne verifie jamais la vigilance pour une ville non francaise`() = runViewModelTest {
        val london = City(
            id = "2643743",
            name = "London",
            country = "United Kingdom",
            latitude = 51.5074,
            longitude = -0.1278,
            countryCode = "GB"
        )

        viewModel.onAddCity(london)
        runCurrent()

        coVerify { cityRepo.addFavorite(london) }
        coVerify(exactly = 0) { vigilanceRepo.getVigilance(eq(london), any(), any()) }
    }

    @Test
    fun `onRemoveCity - demande au repository de nettoyer le cache vigilance du departement`() = runViewModelTest {
        val frenchCity = paris.copy(countryCode = "FR", departmentCode = "75")
        favoritesFlow.value = listOf(frenchCity)
        runCurrent()

        viewModel.onRemoveCity(frenchCity.id)
        runCurrent()

        coVerify { cityRepo.removeFavorite(frenchCity.id) }
        coVerify(exactly = 1) { vigilanceRepo.clearCacheForDepartment("75") }
    }

    @Test
    fun `onRemoveCity - one cache failure does not skip the other cleanups`() =
        runViewModelTest {
            val frenchCity = paris.copy(countryCode = "FR", departmentCode = "75")
            favoritesFlow.value = listOf(frenchCity)
            runCurrent()
            coEvery { forecastRepo.clearCacheForCity(frenchCity.id) } throws
                IllegalStateException("room unavailable")

            viewModel.onRemoveCity(frenchCity.id)
            runCurrent()

            coVerify(exactly = 1) { marineRepo.clear(frenchCity.id) }
            coVerify(exactly = 1) { vigilanceRepo.clearCacheForDepartment("75") }
        }

    @Test
    fun `onRemoveCity - délègue au repo`() = runViewModelTest {
        viewModel.onRemoveCity("1")
        coVerify { cityRepo.removeFavorite("1") }
    }

    @Test
    fun `onRemoveCity - purge la ville des notifications et annule les workers devenus inutiles`() =
        runViewModelTest {
            favoritesFlow.value = listOf(paris)
            notificationSettingsFlow.value = NotificationSettings(
                dailySummaryEnabled = true,
                divergenceAlertsEnabled = true,
                cityIds = setOf(paris.id)
            )
            runCurrent()

            viewModel.onRemoveCity(paris.id)
            runCurrent()

            assertEquals(emptySet<String>(), notificationSettingsFlow.value.cityIds)
            verify(exactly = 1) {
                WeatherNotificationScheduler.reschedule(
                    appContext,
                    notificationSettingsFlow.value,
                    kickAlertsImmediately = false
                )
            }
        }

    @Test
    fun `onRemoveCity - echec de synchronisation notifications avertit utilisateur`() =
        runViewModelTest {
            favoritesFlow.value = listOf(paris)
            notificationSettingsFlow.value = NotificationSettings(
                dailySummaryEnabled = true,
                cityIds = setOf(paris.id)
            )
            coEvery { prefs.updateNotificationSettings(any()) } throws
                IllegalStateException("preferences unavailable")
            runCurrent()

            viewModel.actionFeedback.test {
                viewModel.onRemoveCity(paris.id)
                val event = awaitItem()
                assertEquals(
                    com.meteocompare.app.R.string.toast_city_removed_notification_warning,
                    event.messageRes
                )
                assertEquals(
                    com.meteocompare.app.ui.components.AppToastType.WARNING,
                    event.type
                )
            }
            coVerify(exactly = 1) { cityRepo.removeFavorite(paris.id) }
        }

    @Test
    fun `onRemoveCity - echec de replanification notifications avertit utilisateur`() =
        runViewModelTest {
            favoritesFlow.value = listOf(paris)
            notificationSettingsFlow.value = NotificationSettings(
                divergenceAlertsEnabled = true,
                cityIds = setOf(paris.id)
            )
            every {
                WeatherNotificationScheduler.reschedule(any(), any(), any())
            } throws IllegalStateException("WorkManager unavailable")
            runCurrent()

            viewModel.actionFeedback.test {
                viewModel.onRemoveCity(paris.id)
                val event = awaitItem()
                assertEquals(
                    com.meteocompare.app.R.string.toast_city_removed_notification_warning,
                    event.messageRes
                )
                assertEquals(
                    com.meteocompare.app.ui.components.AppToastType.WARNING,
                    event.type
                )
            }
        }

    @Test
    fun `addCityState - query trop court (1 char) ne déclenche pas de recherche`() =
        runViewModelTest {
            backgroundScope.launch { viewModel.addCityState.collect {} }

            viewModel.onSearchQueryChanged("P")
            advanceTimeBy(500)

            coVerify(exactly = 0) { cityRepo.searchCities(any()) }
        }

    @Test
    fun `addCityState - debounce 700ms - frappes rapides ne déclenchent qu'une seule requête`() =
        runViewModelTest {
            coEvery { cityRepo.searchCities(any()) } returns ApiResult.Success(listOf(paris))
            backgroundScope.launch { viewModel.addCityState.collect {} }

            viewModel.onSearchQueryChanged("Pa")
            advanceTimeBy(100)
            viewModel.onSearchQueryChanged("Par")
            advanceTimeBy(100)
            viewModel.onSearchQueryChanged("Pari")
            advanceTimeBy(100)
            viewModel.onSearchQueryChanged("Paris")
            // 4 changements en 300 ms. debounce(700) attend ensuite
            // 700 ms de silence avant de lancer uniquement la dernière recherche.
            advanceTimeBy(699)
            runCurrent()
            coVerify(exactly = 0) { cityRepo.searchCities(any()) }

            advanceTimeBy(1)
            runCurrent()
            coVerify(exactly = 1) { cityRepo.searchCities("Paris") }
            coVerify(exactly = 0) { cityRepo.searchCities("Pa") }
            coVerify(exactly = 0) { cityRepo.searchCities("Par") }
            coVerify(exactly = 0) { cityRepo.searchCities("Pari") }
        }

    @Test
    fun `addCityState - une recherche en succès expose les results et clear l'error`() =
        runViewModelTest {
            coEvery { cityRepo.searchCities("Paris") } returns ApiResult.Success(listOf(paris))

            viewModel.addCityState.test {
                awaitItem() // initial vide
                viewModel.onSearchQueryChanged("Paris")
                advanceTimeBy(700)
                runCurrent()

                // Plusieurs émissions possibles via combine — on attend l'état final
                var state = awaitItem()
                while (state.results.isEmpty() && state.error == null) {
                    state = awaitItem()
                }
                assertEquals(listOf(paris), state.results)
                assertNull(state.error)
                assertEquals(false, state.isSearching)
            }
        }

    @Test
    fun `addCityState - recherche en erreur expose error + results vides`() = runViewModelTest {
        coEvery { cityRepo.searchCities("Xyz") } returns
            ApiResult.Error(RuntimeException("net"), "Pas de connexion")

        viewModel.addCityState.test {
            awaitItem()
            viewModel.onSearchQueryChanged("Xyz")
            advanceTimeBy(700)
            runCurrent()

            var state = awaitItem()
            while (state.error == null) state = awaitItem()
            assertEquals("Pas de connexion", state.error)
            assertTrue(state.results.isEmpty())
        }
    }

    @Test
    fun `cache ancien sans date du jour nest pas presente comme prevision daujourdhui`() = runViewModelTest {
        val yesterday = LocalDate.of(2026, 6, 27)
        val stale = CityForecast(
            city = paris,
            seriesByModel = mapOf(
                WeatherModel.GFS to ForecastSeries(
                    model = WeatherModel.GFS,
                    hourly = HourlyForecast(
                        timestamps = listOf(testNow.minusSeconds(24 * 3600)),
                        temperature2m = listOf(18.0),
                        precipitation = listOf(0.0),
                        windSpeed10m = listOf(5.0)
                    ),
                    daily = DailyForecast(
                        dates = listOf(yesterday),
                        tempMax = listOf(22.0),
                        tempMin = listOf(14.0),
                        precipitationSum = listOf(0.0),
                        windSpeedMax = listOf(10.0)
                    )
                )
            )
        )
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Success(stale))
        val vm = createViewModel()

        vm.uiState.test {
            awaitItem()
            favoritesFlow.value = listOf(paris)
            var state = awaitItem()
            while (state.items.firstOrNull()?.forecast !is ForecastState.Error) state = awaitItem()
            assertEquals(
                com.meteocompare.app.R.string.forecast_error_no_today,
                (state.items.first().forecast as ForecastState.Error).messageRes
            )
        }
    }

    @Test
    fun `forecast frais aligne la date de presentation quand lhorloge device est hors fenetre`() =
        runViewModelTest {
            // Simule un émulateur restauré avec une date civile en retard d'un jour :
            // l'API fraîche considère le 29 comme « today », le device croit être le 28.
            val apiToday = LocalDate.of(2026, 6, 29)
            val fresh = CityForecast(
                city = paris,
                seriesByModel = mapOf(
                    WeatherModel.GFS to ForecastSeries(
                        model = WeatherModel.GFS,
                        hourly = HourlyForecast(
                            timestamps = listOf(Instant.parse("2026-06-29T12:00:00Z")),
                            temperature2m = listOf(21.0),
                            precipitation = listOf(0.0),
                            windSpeed10m = listOf(7.0)
                        ),
                        daily = DailyForecast(
                            dates = listOf(apiToday, apiToday.plusDays(1)),
                            tempMax = listOf(25.0, 24.0),
                            tempMin = listOf(15.0, 14.0),
                            precipitationSum = listOf(0.0, 1.0),
                            windSpeedMax = listOf(10.0, 12.0)
                        )
                    )
                ),
                fetchedAt = testNow
            )
            coEvery {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            } returns flowOf(ApiResult.Success(fresh))
            val vm = createViewModel()

            vm.uiState.test {
                awaitItem()
                favoritesFlow.value = listOf(paris)
                var state = awaitItem()
                while (state.items.firstOrNull()?.forecast !is ForecastState.Loaded) state = awaitItem()
                val loaded = state.items.first().forecast as ForecastState.Loaded
                assertEquals(apiToday, loaded.today.date)
                assertEquals(21.0, loaded.currentTemp!!, 0.001)
            }
        }

    @Test
    fun `onRetry - succes reseau sans daily ne produit pas un toast de succes`() = runViewModelTest {
        val noDaily = CityForecast(
            city = paris,
            seriesByModel = mapOf(
                WeatherModel.GFS to ForecastSeries(
                    model = WeatherModel.GFS,
                    hourly = HourlyForecast(
                        timestamps = listOf(testNow),
                        temperature2m = listOf(20.0),
                        precipitation = listOf(0.0),
                        windSpeed10m = listOf(5.0)
                    ),
                    daily = DailyForecast(
                        dates = emptyList(),
                        tempMax = emptyList(),
                        tempMin = emptyList(),
                        precipitationSum = emptyList(),
                        windSpeedMax = emptyList()
                    )
                )
            ),
            fetchedAt = testNow
        )
        coEvery {
            forecastRepo.refreshCityForecast(eq(paris), any(), any())
        } returns ApiResult.Success(noDaily)

        val vm = createViewModel()

        // Ce test cible uniquement le contrat de feedback de onRetry.
        // Attendre auparavant un état Error du stream introduit une course
        // inutile entre stateIn(WhileSubscribed), syncStreams et Turbine sous
        // UnconfinedTestDispatcher, et peut provoquer un timeout sans rapport
        // avec le comportement réellement testé.
        vm.actionFeedback.test {
            vm.onRetry(paris)
            val feedback = awaitItem()
            assertEquals(com.meteocompare.app.R.string.forecast_error_no_today, feedback.messageRes)
            assertNotEquals(com.meteocompare.app.R.string.toast_city_refresh_success, feedback.messageRes)
            assertEquals(com.meteocompare.app.ui.components.AppToastType.ERROR, feedback.type)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `heure de depart mini forecast conserve le slot courant meme sans donnees`() = runViewModelTest {
        val lateNow = Instant.parse("2026-06-28T12:56:00Z")
        val lateClock = Clock.fixed(lateNow, ZoneOffset.UTC)
        val daily = DailyForecast(
            dates = listOf(LocalDate.of(2026, 6, 28)),
            tempMax = listOf(24.0),
            tempMin = listOf(16.0),
            precipitationSum = listOf(0.0),
            windSpeedMax = listOf(10.0)
        )
        val forecast = CityForecast(
            city = paris,
            seriesByModel = mapOf(
                WeatherModel.GFS to ForecastSeries(
                    model = WeatherModel.GFS,
                    hourly = HourlyForecast(
                        timestamps = listOf(Instant.parse("2026-06-28T13:00:00Z")),
                        temperature2m = listOf(22.0),
                        precipitation = listOf(0.0),
                        windSpeed10m = listOf(8.0)
                    ),
                    daily = daily
                )
            )
        )
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Success(forecast))
        val vm = createViewModel(clock = lateClock)

        vm.uiState.test {
            awaitItem()
            favoritesFlow.value = listOf(paris)
            var state = awaitItem()
            while (state.items.firstOrNull()?.forecast !is ForecastState.Loaded) state = awaitItem()
            val loaded = state.items.first().forecast as ForecastState.Loaded
            assertEquals(LocalDateTime.of(2026, 6, 28, 12, 0), loaded.hourlyStartTime)
            assertNull(loaded.next24hTemps.first())
        }
    }

    @Test
    fun `home avance automatiquement de slot sans refresh reseau`() = runViewModelTest {
        val mutableClock = MutableClock(Instant.parse("2026-06-28T12:59:30Z"))
        val forecast = buildHourlyShiftForecast(paris)
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Success(forecast))
        val vm = createViewModel(clock = mutableClock)

        vm.uiState.test {
            awaitItem()
            favoritesFlow.value = listOf(paris)
            var state = awaitItem()
            while (state.items.firstOrNull()?.forecast !is ForecastState.Loaded) {
                state = awaitItem()
            }
            val initial = state.items.first().forecast as ForecastState.Loaded
            assertEquals(10.0, initial.currentTemp ?: error("température initiale absente"), 0.001)

            mutableClock.currentInstant = Instant.parse("2026-06-28T13:01:00Z")
            advanceTimeBy(30_000L)
            runCurrent()

            var shifted = awaitItem()
            while ((shifted.items.firstOrNull()?.forecast as? ForecastState.Loaded)
                    ?.currentTemp != 20.0
            ) {
                shifted = awaitItem()
            }
            val loaded = shifted.items.first().forecast as ForecastState.Loaded
            assertEquals(20.0, loaded.currentTemp ?: error("température suivante absente"), 0.001)
            assertEquals(LocalDateTime.of(2026, 6, 28, 13, 0), loaded.hourlyStartTime)
            assertEquals(mutableClock.currentInstant, loaded.calculatedAt)
            coVerify(exactly = 0) { forecastRepo.refreshCityForecast(any(), any(), any()) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `reprise hors ligne remet immediatement la home au bon slot`() = runViewModelTest {
        val mutableClock = MutableClock(Instant.parse("2026-06-28T12:59:30Z"))
        coEvery {
            forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
        } returns flowOf(ApiResult.Success(buildHourlyShiftForecast(paris)))
        val vm = createViewModel(clock = mutableClock)
        backgroundScope.launch { vm.uiState.collect {} }
        favoritesFlow.value = listOf(paris)
        vm.uiState.first {
            (it.items.firstOrNull()?.forecast as? ForecastState.Loaded)?.currentTemp == 10.0
        }
        clearMocks(forecastRepo, answers = false, recordedCalls = true)

        onlineFlow.value = false
        mutableClock.currentInstant = Instant.parse("2026-06-28T13:01:00Z")
        vm.refreshIfStale()
        runCurrent()

        val loaded = vm.uiState.value.items.single().forecast as ForecastState.Loaded
        assertEquals(20.0, loaded.currentTemp ?: Double.NaN, 0.001)
        assertEquals(mutableClock.currentInstant, loaded.calculatedAt)
        coVerify(exactly = 1) {
            forecastRepo.getCityForecastStream(
                eq(paris), any(), any(), eq(false), eq(RefreshInterval.DEFAULT.millis)
            )
        }
    }

    @Test
    fun `home mini timeline receives condition probability and amount from the same hourly aggregate`() =
        runViewModelTest {
            val daily = DailyForecast(
                dates = listOf(LocalDate.of(2026, 6, 28)),
                tempMax = listOf(24.0),
                tempMin = listOf(16.0),
                precipitationSum = listOf(1.2),
                windSpeedMax = listOf(10.0)
            )
            val forecast = CityForecast(
                city = paris,
                seriesByModel = mapOf(
                    WeatherModel.GFS to ForecastSeries(
                        model = WeatherModel.GFS,
                        hourly = HourlyForecast(
                            // WMO/temperature at H describe H; the rain displayed for
                            // [H, H+1h) is timestamped H+1 by Open-Meteo.
                            timestamps = listOf(testNow, testNow.plusSeconds(3600)),
                            temperature2m = listOf(18.0, 18.0),
                            precipitation = listOf(0.0, 1.2),
                            windSpeed10m = listOf(8.0, 8.0),
                            weatherCode = listOf(61, 61),
                            precipitationProbability = listOf(5, 80),
                            cloudCover = listOf(90, 90)
                        ),
                        daily = daily
                    )
                )
            )
            coEvery {
                forecastRepo.getCityForecastStream(eq(paris), any(), any(), any(), any())
            } returns flowOf(ApiResult.Success(forecast))
            val vm = createViewModel()

            vm.uiState.test {
                awaitItem()
                favoritesFlow.value = listOf(paris)
                var state = awaitItem()
                while (state.items.firstOrNull()?.forecast !is ForecastState.Loaded) state = awaitItem()
                val loaded = state.items.first().forecast as ForecastState.Loaded

                assertEquals(24, loaded.next24hTemps.size)
                assertEquals(24, loaded.next24hPrecipProb.size)
                assertEquals(24, loaded.next24hPrecipMm.size)
                assertEquals(24, loaded.next24hConditions.size)
                assertEquals(18.0, loaded.next24hTemps.first() ?: error("temperature absente"), 0.001)
                assertEquals(80, loaded.next24hPrecipProb.first())
                assertEquals(1.2, loaded.next24hPrecipMm.first() ?: error("pluie absente"), 0.001)
                assertEquals(WeatherCondition.RAIN, loaded.next24hConditions.first())
            }
        }

    @Test
    fun `adding or resuming a city never probes marine automatically`() = runViewModelTest {
        viewModel.uiState.test {
            awaitItem()
            favoritesFlow.value = listOf(paris)

            var state = awaitItem()
            while (state.items.none { it.city.id == paris.id }) state = awaitItem()
            runCurrent()

            // Retour au premier plan : prévisions et vigilance peuvent se
            // revalider, mais la partie marine doit rester 100 % opt-in.
            viewModel.refreshIfStale()
            runCurrent()

            // Même règle après une reconnexion réseau.
            onlineFlow.value = false
            runCurrent()
            onlineFlow.value = true
            runCurrent()

            coVerify(exactly = 0) { marineRepo.getFreshCached(any()) }
            coVerify(exactly = 0) { marineRepo.getCached(any()) }
            coVerify(exactly = 0) { marineRepo.getMarine(any(), any()) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `marine repository is called only after explicit marine action`() = runViewModelTest {
        val coastal = mockk<MarineForecast>()
        every { coastal.coastal } returns true
        coEvery { marineRepo.getMarine(paris, forceRefresh = true) } returns ApiResult.Success(coastal)

        favoritesFlow.value = listOf(paris)
        runCurrent()

        // Aucun pré-fetch avant l'action du menu.
        coVerify(exactly = 0) { marineRepo.getMarine(any(), any()) }

        viewModel.onMarineAction(paris)
        runCurrent()

        coVerify(exactly = 1) { marineRepo.getMarine(paris, forceRefresh = true) }
        coVerify(exactly = 0) { marineRepo.getMarine(paris, forceRefresh = false) }
        coVerify(exactly = 1) { cityRepo.setMarineEnabled(paris.id, true) }
    }

    // ──────────────── Helpers ────────────────

    private fun buildScenarioForecast(city: City): CityForecast {
        val today = LocalDate.of(2026, 6, 28)
        val values = linkedMapOf(
            WeatherModel.GFS to 10.0,
            WeatherModel.ECMWF to 10.4,
            WeatherModel.ARPEGE_EUROPE to 10.8,
            WeatherModel.UKMO_GLOBAL to 20.0,
            WeatherModel.GEM_GLOBAL to 20.4
        )
        return CityForecast(
            city = city,
            seriesByModel = values.mapValues { (model, value) ->
                ForecastSeries(
                    model = model,
                    hourly = HourlyForecast(
                        timestamps = listOf(testNow),
                        temperature2m = listOf(value),
                        precipitation = listOf(0.0),
                        windSpeed10m = listOf(10.0)
                    ),
                    daily = DailyForecast(
                        dates = listOf(today),
                        tempMax = listOf(value + 2.0),
                        tempMin = listOf(value - 6.0),
                        precipitationSum = listOf(0.0),
                        windSpeedMax = listOf(10.0)
                    )
                )
            }
        )
    }

    private fun buildForecast(
        city: City,
        dailyMaxTemp: Double,
        model: WeatherModel = WeatherModel.AROME_FRANCE_HD
    ): CityForecast {
        val today = LocalDate.of(2026, 6, 28)
        val now = testNow
        val daily = DailyForecast(
            dates = listOf(today),
            tempMax = listOf(dailyMaxTemp),
            tempMin = listOf(dailyMaxTemp - 8),
            precipitationSum = listOf(0.0),
            windSpeedMax = listOf(10.0)
        )
        val hourly = HourlyForecast(
            timestamps = listOf(now),
            temperature2m = listOf(dailyMaxTemp - 2),
            precipitation = listOf(0.0),
            windSpeed10m = listOf(10.0)
        )
        val series = ForecastSeries(
            model = model,
            hourly = hourly,
            daily = daily
        )
        return CityForecast(
            city = city,
            seriesByModel = mapOf(model to series),
            errors = emptyMap()
        )
    }

    private fun buildHourlyShiftForecast(city: City): CityForecast {
        val daily = DailyForecast(
            dates = listOf(LocalDate.of(2026, 6, 28)),
            tempMax = listOf(22.0),
            tempMin = listOf(8.0),
            precipitationSum = listOf(0.0),
            windSpeedMax = listOf(10.0)
        )
        val hourly = HourlyForecast(
            timestamps = listOf(
                Instant.parse("2026-06-28T12:00:00Z"),
                Instant.parse("2026-06-28T13:00:00Z")
            ),
            temperature2m = listOf(10.0, 20.0),
            precipitation = listOf(0.0, 1.0),
            windSpeed10m = listOf(5.0, 15.0),
            weatherCode = listOf(0, 61)
        )
        val model = WeatherModel.AROME_FRANCE_HD
        return CityForecast(
            city = city,
            seriesByModel = mapOf(
                model to ForecastSeries(model = model, hourly = hourly, daily = daily)
            ),
            fetchedAt = Instant.parse("2026-06-28T12:00:00Z")
        )
    }

    /** Dispatcher contrôlé qui permet de terminer deux calculs dans l'ordre inverse. */
    private class ReorderingDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        val size: Int get() = tasks.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun runFirst() = tasks.removeFirst().run()

        fun runLast() = tasks.removeLast().run()
    }
}

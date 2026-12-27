package com.meteocompare.app.ui.citylist

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meteocompare.app.BuildConfig
import com.meteocompare.app.data.repository.CurrentLocationStore
import com.meteocompare.app.R
import com.meteocompare.app.core.network.ApiResult
import com.meteocompare.app.core.network.NetworkMonitor
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.domain.util.forecastDailyWindDirection
import com.meteocompare.app.core.util.runSuspendCatching
import com.meteocompare.app.di.DefaultDispatcher
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.UvForecast
import com.meteocompare.app.domain.model.ForecastEngine
import com.meteocompare.app.domain.model.RefreshInterval
import com.meteocompare.app.domain.model.VigilanceForecast
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.repository.CityRepository
import com.meteocompare.app.domain.repository.ForecastRepository
import com.meteocompare.app.domain.repository.MarineRepository
import com.meteocompare.app.domain.repository.UserPreferencesRepository
import com.meteocompare.app.domain.repository.VigilanceRepository
import com.meteocompare.app.domain.repository.UvIndexRepository
import com.meteocompare.app.domain.usecase.estimatedHourlySunshineDetailsFromModels
import com.meteocompare.app.domain.usecase.isUncertain
import com.meteocompare.app.domain.util.forecastSolarWindow
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.domain.usecase.ForecastEngineContextProvider
import com.meteocompare.app.domain.util.ForecastAggregates
import com.meteocompare.app.domain.util.WeatherScenarioBuilder
import com.meteocompare.app.domain.util.forecastPresentationTicks
import com.meteocompare.app.domain.util.hasForecastPresentationChanged
import com.meteocompare.app.notification.WeatherNotificationScheduler
import com.meteocompare.app.ui.components.AppToastEvent
import kotlinx.coroutines.CancellationException
import com.meteocompare.app.domain.model.isForecastStale
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** La Home attend la restauration DataStore avant de rendre les cartes. */
data class HomeExpansionState(
    val isReady: Boolean = false,
    val expandedCityId: String? = null
)

sealed interface MarineFeedback {
    data object Enabled : MarineFeedback
    data object Refreshed : MarineFeedback
    data object NotCoastal : MarineFeedback
    data class Error(val message: String) : MarineFeedback
}

@HiltViewModel
@OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CityListViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val cityRepository: CityRepository,
    private val forecastRepository: ForecastRepository,
    private val marineRepository: MarineRepository,
    private val vigilanceRepository: VigilanceRepository,
    private val networkMonitor: NetworkMonitor,
    private val confidenceCalculator: ConfidenceCalculator,
    private val userPreferences: UserPreferencesRepository,
    private val clock: Clock,
    @param:DefaultDispatcher private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val engineContextProvider: ForecastEngineContextProvider,
    private val uvIndexRepository: UvIndexRepository,
    private val historicalWeatherRepository: dagger.Lazy<com.meteocompare.app.data.repository.HistoricalWeatherRepository>
) : ViewModel() {

    private val _homeExpansion = MutableStateFlow(HomeExpansionState())
    val homeExpansion: StateFlow<HomeExpansionState> = _homeExpansion
    private var knownHomeCityIds: List<String>? = null
    private var currentHomeCityIds: List<String> = emptyList()
    // Une seule coroutine écrit en ordre ; une sélection rapide ne peut pas être
    // écrasée par une sauvegarde plus lente partie avant elle.
    private val homeSelectionWrites = Channel<String>(Channel.CONFLATED)

    /** Sélection immédiate côté UI, puis persistance hors du thread d'affichage. */
    fun onHomeCityExpanded(cityId: String) {
        if (!_homeExpansion.value.isReady || cityId !in currentHomeCityIds) return
        if (_homeExpansion.value.expandedCityId == cityId) return
        _homeExpansion.value = HomeExpansionState(isReady = true, expandedCityId = cityId)
        homeSelectionWrites.trySend(cityId)
    }

    /** Persist only when a user finishes rearranging the cards. */
    fun onReorderHomeCities(cityIds: List<String>) {
        viewModelScope.launch {
            runSuspendCatching { cityRepository.reorderFavorites(cityIds) }
                .onFailure { error ->
                    android.util.Log.w("MeteoCompare/Home", "Unable to save city order", error)
                    _actionFeedback.send(AppToastEvent.error(R.string.home_reorder_save_error))
                }
        }
    }

    private val forecastsById = MutableStateFlow<Map<String, ForecastState>>(emptyMap())
    /** Dernières données brutes : changer de moteur recalcule sans refetch réseau. */
    private val rawForecastsById = MutableStateFlow<Map<String, CityForecast>>(emptyMap())
    private val vigilanceById = MutableStateFlow<Map<String, VigilanceForecast>>(emptyMap())
    private val uvById = MutableStateFlow<Map<String, UvForecast>>(emptyMap())
    // UV belongs to coordinates, not to a favorite's display name or model selection.
    // Tracking only the city ID would leave the previous location's UV on screen
    // if a favorite is replaced while retaining the same ID.
    private val requestedUvLocations = mutableMapOf<String, Pair<Double, Double>>()
    private val vigilanceJobs = mutableMapOf<String, Job>()
    private val vigilanceCoastModeById = mutableMapOf<String, Boolean>()
    private val freshnessNow = MutableStateFlow(clock.instant())

    /** Raw cache timestamps remain available even if an expired forecast cannot be presented. */
    private fun hasStaleForecast(city: City, forecasts: Map<String, CityForecast>, now: Instant): Boolean {
        val forecast = forecasts[city.id] ?: return false
        if (forecast.city.latitude != city.latitude || forecast.city.longitude != city.longitude) return false
        return isForecastStale(forecast.fetchedAt, now)
    }

    // One decoding of the favorites JSON for the four long-lived Home consumers.
    // Keep direct repository reads at destructive/action boundaries, not replayed state.
    private val favorites = cityRepository.observeFavorites()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    val startupCityId: StateFlow<String?> = cityRepository.observeStartupCityId()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** UI-only signal: the clock can expose the action, but never starts a network request. */
    val manualRefreshNeeded: StateFlow<Boolean> = combine(
        favorites,
        rawForecastsById,
        userPreferences.observeRefreshInterval(),
        freshnessNow
    ) { cities, forecasts, interval, now ->
        interval == RefreshInterval.MANUAL && cities.any { hasStaleForecast(it, forecasts, now) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _isRefreshing = MutableStateFlow(false)
    private val _isOnline = MutableStateFlow(true) // Wait for the shared, stabilized connectivity observer.
    private val marineLoadingIds = MutableStateFlow<Set<String>>(emptySet())
    private val _marineFeedback = Channel<MarineFeedback>(capacity = Channel.BUFFERED)
    val marineFeedback = _marineFeedback.receiveAsFlow()
    private val _actionFeedback = Channel<AppToastEvent>(capacity = Channel.BUFFERED)
    val actionFeedback = _actionFeedback.receiveAsFlow()

    // Tracking des jobs de stream par cityId. Sert à les canceller proprement
    // quand une ville est retirée des favoris ou quand les modèles sélectionnés
    // changent (auquel cas on relance avec la nouvelle config).
    private val streamJobs = mutableMapOf<String, Job>()
    private val retryJobs = mutableMapOf<String, Job>()
    /** Relance cache-aware déclenchée au retour au premier plan/réseau. */
    private var policyRefreshJob: Job? = null
    private var manualRefreshJob: Job? = null

    // Les streams cache+réseau sont finis. Une ville reste donc marquée comme
    // initialisée après la fin normale de son stream, sinon l'ajout d'un autre
    // favori relancerait tous les anciens streams (et potentiellement le réseau).
    private val initializedCityIds = mutableSetOf<String>()

    // Index courant des favoris, maintenu sur le Main dispatcher par
    // [syncStreams]. Il permet d'ignorer une mise à jour tardive reçue juste
    // après la suppression d'une ville.
    private var favoriteCitiesById: Map<String, City> = emptyMap()

    // Snapshot de la dernière configuration de stream. L'intervalle fait
    // partie de la clé : il détermine la fraîcheur acceptable du cache au
    // moment de la souscription.
    private var lastStreamConfig: Pair<List<WeatherModel>, RefreshInterval>? = null
    private var streamConfigGeneration: Long = 0L
    private val appliedConfigGenerationByCity = mutableMapOf<String, Long>()
    private val appliedRequestedModelsByCity = mutableMapOf<String, Set<WeatherModel>>()

    private val auxiliaryUiState = combine(marineLoadingIds, vigilanceById, uvById) { marineLoading, vigilance, uv ->
        Triple(marineLoading, vigilance, uv)
    }

    val uiState: StateFlow<CityListUiState> = combine(
        favorites,
        forecastsById,
        _isRefreshing,
        _isOnline,
        auxiliaryUiState
    ) { cities, cache, refreshing, online, auxiliary ->
        val (marineLoading, vigilance, uv) = auxiliary
        CityListUiState(
            items = cities.map { city ->
                CityCardState(
                    city = city,
                    forecast = cache[city.id] ?: ForecastState.Loading,
                    vigilance = vigilance[city.id]?.takeIf { city.isFrenchLocation },
                    isMarineLoading = city.id in marineLoading,
                    uvForecast = uv[city.id]
                )
            },
            isRefreshing = refreshing,
            isOnline = online
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CityListUiState()
    )

    // ─── Add city sheet state (inchangé) ────────────────────────────────────
    private val _searchQuery = MutableStateFlow("")
    private val _isSearching = MutableStateFlow(false)
    private val _searchError = MutableStateFlow<String?>(null)

    private val searchResults: StateFlow<List<City>> = _searchQuery
        .debounce(700)
        .distinctUntilChanged()
        .flatMapLatest { query ->
            if (query.length < 3) {
                _isSearching.value = false
                flowOf(emptyList())
            } else {
                flow {
                    _isSearching.value = true
                    _searchError.value = null
                    try {
                        val result = runSuspendCatching {
                            cityRepository.searchCities(query)
                        }.getOrElse {
                            _actionFeedback.send(AppToastEvent.error(R.string.toast_action_error))
                            emit(emptyList())
                            return@flow
                        }
                        when (result) {
                            is ApiResult.Success -> emit(result.data)
                            is ApiResult.Error -> {
                                _searchError.value = result.message
                                emit(emptyList())
                            }
                        }
                    } finally {
                        // Reste vrai sinon lorsqu'un repository inattendu lève
                        // pendant la recherche ou quand flatMapLatest annule la
                        // requête parce que l'utilisateur continue à taper.
                        _isSearching.value = false
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val addCityState: StateFlow<AddCityUiState> = combine(
        _searchQuery, searchResults, _isSearching, _searchError
    ) { query, results, searching, error ->
        AddCityUiState(query, results, searching, error)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AddCityUiState()
    )

    init {
        viewModelScope.launch {
            for (cityId in homeSelectionWrites) {
                runSuspendCatching { userPreferences.setHomeExpandedCityId(
                    if (CurrentLocationStore.isCurrentCity(cityId)) CurrentLocationStore.WIDGET_CITY_ID
                    else cityId
                ) }
                    .onFailure { android.util.Log.w("MeteoCompare/Home", "Unable to save expanded city", it) }
            }
        }
        viewModelScope.launch {
            // Lire la préférence avant les favoris : une émission initiale de la
            // liste ne doit jamais interpréter les favoris restaurés comme des
            // nouvelles villes et écraser le choix de l'utilisateur.
            val restoredId = runSuspendCatching {
                userPreferences.observeHomeExpandedCityId().first()
            }.getOrNull()
            favorites
                .map { cities -> cities.map { it.id } }
                .distinctUntilChanged()
                .collect { cityIds ->
                    val previousIds = knownHomeCityIds
                    val currentSelection = _homeExpansion.value
                    val priorSelection = if (currentSelection.isReady) {
                        currentSelection.expandedCityId
                    } else {
                        restoredId
                    }
                    // Only the stable logical marker is persisted: never write
                    // coordinates or a grid ID to backed-up Home preferences.
                    val resolvedPrior = when {
                        priorSelection == CurrentLocationStore.WIDGET_CITY_ID ->
                            cityIds.firstOrNull(CurrentLocationStore::isCurrentCity)
                        priorSelection != null && CurrentLocationStore.isCurrentCity(priorSelection) &&
                            priorSelection !in cityIds -> cityIds.firstOrNull(CurrentLocationStore::isCurrentCity)
                        else -> priorSelection
                    }
                    // A new grid cell is NOT a newly added favorite: otherwise
                    // location movement would steal expansion from a fixed city.
                    val previousForSelection = if (previousIds?.any(CurrentLocationStore::isCurrentCity) == true &&
                        cityIds.any(CurrentLocationStore::isCurrentCity)) {
                        previousIds.filterNot(CurrentLocationStore::isCurrentCity) +
                            cityIds.filter(CurrentLocationStore::isCurrentCity)
                    } else previousIds ?: cityIds
                    val active = resolveExpandedCityId(
                        expandedCityId = resolvedPrior,
                        previousCityIds = previousForSelection,
                        cityIds = cityIds
                    )
                    currentHomeCityIds = cityIds
                    knownHomeCityIds = cityIds
                    _homeExpansion.value = HomeExpansionState(
                        isReady = true,
                        expandedCityId = active
                    )
                    // Fallback après suppression, ou une nouvelle ville ajoutée.
                    // Une liste initiale vide ne doit pas effacer la préférence.
                    if (active != null && active != priorSelection) {
                        homeSelectionWrites.trySend(active)
                    }
                }
        }

        observePresentationTime()

        viewModelScope.launch {
            networkMonitor.observeOnline().collect { online ->
                val wasOnline = _isOnline.value
                _isOnline.value = online
                if (online && !wasOnline) {
                    // Ferme la course où un check Vigilance a observé l'état
                    // hors ligne mais n'a pas encore quitté sa coroutine : un
                    // simple appel cache-aware le verrait encore actif et le
                    // sauterait. Le repository limite toujours le réseau via TTL.
                    vigilanceJobs.values.forEach { it.cancel() }
                    vigilanceJobs.clear()
                    // Une seule porte d'entrée remet à jour prévisions et Vigilance.
                    // La partie marine reste strictement pilotée par l'action utilisateur
                    // et n'est jamais sondée automatiquement au retour réseau.
                    refreshIfStale()
                }
            }
        }

        // Le moteur change uniquement la centrale dérivée. On recalcule donc
        // les cartes depuis les forecasts bruts déjà en mémoire, sans annuler
        // ni relancer les streams cache/réseau.
        viewModelScope.launch {
            userPreferences.observeForecastEngine().distinctUntilChanged().collectLatest { engine ->
                runSuspendCatching {
                    rawForecastsById.value.forEach { (id, forecast) ->
                        if (id !in favoriteCitiesById) return@forEach
                        val mapped = toForecastState(
                            result = ApiResult.Success(forecast),
                            engineOverride = engine
                        )
                        // Le calcul quitte Main. Entre-temps un refresh peut avoir
                        // remplacé le forecast brut ou la ville peut avoir été
                        // supprimée. Ne jamais réappliquer alors l'ancien snapshot.
                        forecastsById.update { states ->
                            if (id !in favoriteCitiesById ||
                                rawForecastsById.value[id] !== forecast
                            ) {
                                states
                            } else {
                                states + (id to mapped)
                            }
                        }
                    }
                }.onFailure { error ->
                    android.util.Log.w(
                        "MeteoCompare/CityList",
                        "Unable to apply forecast engine change",
                        error
                    )
                }
            }
        }

        // Le cœur : on combine favoris + modèles sélectionnés + intervalle.
        // Quand l'une de ces sources change, on réajuste les streams.
        //
        // ─── distinctUntilChanged {} pour éviter les cancel-relaunch inutiles ──
        // Les Flows amont sont maintenant distinctUntilChanged côté repository
        // (voir UserPreferencesRepositoryImpl), mais le combine amalgame trois
        // sources — chaque tick d'une source déclenche une combine emission,
        // même si les autres sources n'ont pas changé. Le distinctUntilChanged
        // ici compare le tuple entier — si (villes, modèles, intervalle) est
        // identique, on ne fait pas de sync.
        //
        // Pourquoi ça matter : sans ce garde, un toggle dark/light (via
        // ThemePreference) ne devrait rien changer aux streams, mais l'ancien
        // code aurait tout de même cancel+relaunch tous les streams parce que
        // la subscription DataStore réémettait — c'était le pic de CPU/network
        // que la question cible.
        viewModelScope.launch {
            combine(
                favorites,
                userPreferences.observeEnabledModels(),
                userPreferences.observeRefreshInterval()
            ) { cities, models, interval ->
                Triple(cities, models, interval)
            }
                .distinctUntilChanged()
                .collect { (cities, models, interval) ->
                    syncStreams(cities, models, interval)
                }
        }

        // Le stream cache+réseau d'une CityCard est volontairement fini. Sans
        // ce canal, un refresh forcé depuis CityDetail écrit bien Room mais la
        // Home déjà présente dans la back stack conserve son ancien timestamp.
        // On applique ici le résultat frais déjà téléchargé : zéro second fetch.
        viewModelScope.launch {
            forecastRepository.observeForecastUpdates().collect { forecast ->
                val city = favoriteCitiesById[forecast.city.id] ?: return@collect
                runSuspendCatching {
                    applyForecastResult(city, ApiResult.Success(forecast))
                }.onFailure { error ->
                    android.util.Log.w(
                        "MeteoCompare/CityList",
                        "Unable to apply external forecast for city=${city.id}",
                        error
                    )
                }
            }
        }
    }

    /**
     * Fait avancer les cartes avec l'horloge sans télécharger à nouveau la
     * météo. Le ticker sonde à la minute, puis la clé de présentation limite
     * le recalcul aux changements d'échéance horaire ou de jour local.
     */
    private fun observePresentationTime() {
        viewModelScope.launch {
            forecastPresentationTicks(clock).collect { now ->
                freshnessNow.value = now
                runSuspendCatching { recalculatePresentation(now) }
                    .onFailure { error ->
                        android.util.Log.w(
                            "MeteoCompare/CityList",
                            "Unable to update forecast presentation",
                            error
                        )
                    }
            }
        }
    }

    private suspend fun recalculatePresentation(now: Instant) {
        val snapshots = rawForecastsById.value
        if (snapshots.isEmpty()) return

        val engine = userPreferences.observeForecastEngine().first()
        val recalculated = snapshots.mapNotNull { (cityId, forecast) ->
            val previous = forecastsById.value[cityId] as? ForecastState.Loaded
                ?: return@mapNotNull null
            val previouslyCalculatedAt = previous.calculatedAt
                ?: return@mapNotNull null
            if (!hasForecastPresentationChanged(
                    forecast = forecast,
                    previouslyCalculatedAt = previouslyCalculatedAt,
                    now = now
                )
            ) return@mapNotNull null

            Triple(
                cityId,
                forecast,
                toForecastState(
                    result = ApiResult.Success(forecast),
                    engineOverride = engine,
                    calculationNow = now
                )
            )
        }
        if (recalculated.isEmpty()) return

        // Un changement de moteur peut avoir lancé son propre calcul pendant
        // le passage sur le dispatcher de calcul. Dans ce cas son résultat est
        // prioritaire et le prochain tick repartira de ce nouvel état.
        if (userPreferences.observeForecastEngine().first() != engine) return

        forecastsById.update { states ->
            recalculated.fold(states) { current, (cityId, forecast, mapped) ->
                when {
                    cityId !in favoriteCitiesById -> current
                    rawForecastsById.value[cityId] !== forecast -> current
                    else -> current + (cityId to mapped)
                }
            }
        }
    }

    /**
     * Relit Room puis laisse la politique utilisateur décider d'un éventuel
     * fetch. Cette voie silencieuse est appelée au retour au premier plan et
     * au retour réseau : elle récupère notamment une prévision plus récente
     * écrite par un widget pendant que l'écran était en arrière-plan.
     *
     * Contrairement au pull-to-refresh, elle ne force jamais le réseau, ne
     * montre pas de spinner et respecte MANUAL. Le coalescing du repository
     * protège aussi le démarrage initial si ON_RESUME arrive en même temps.
     */
    fun refreshIfStale() {
        // Toujours remettre la présentation à l'heure, y compris hors ligne.
        // C'est le rattrapage immédiat après une longue veille du process.
        freshnessNow.value = clock.instant()
        viewModelScope.launch { recalculatePresentation(clock.instant()) }
        val cities = favoriteCitiesById.values.toList()
        // Only a TTL validation: changing theme, engine or timeline never requests UV.
        cities.forEach(::loadUv)
        // La Vigilance a son propre TTL et peut être revalidée à ON_RESUME.
        // La partie marine, elle, n'est jamais préchargée : elle ne doit accéder
        // au repository qu'après une action explicite de l'utilisateur dans le menu.
        syncVigilance(cities)
        // Ne pas court-circuiter hors ligne : Room peut avoir été actualisée
        // par le widget avant la perte réseau. Le repository émet ce cache et
        // son NetworkMonitor empêche ensuite toute requête HTTP.
        if (policyRefreshJob?.isActive == true) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            if (cities.isEmpty()) return@launch
            val models = userPreferences.observeEnabledModels().first()
            val interval = userPreferences.observeRefreshInterval().first()
            val expectedConfig = models to interval
            val expectedGeneration = streamConfigGeneration
            if (lastStreamConfig != expectedConfig) return@launch
            val maxCacheAgeMs = interval.maxCacheAgeMs
            val limiter = Semaphore(MAX_CONCURRENT_CITY_REFRESHES)
            coroutineScope {
                cities.map { city ->
                    async {
                        limiter.withPermit {
                            runSuspendCatching {
                                forecastRepository.getCityForecastStream(
                                    city = city,
                                    models = models,
                                    maxCacheAgeMs = maxCacheAgeMs
                                ).collect { result ->
                                    applyForecastResult(
                                        city = city,
                                        result = result,
                                        expectedConfigGeneration = expectedGeneration,
                                        expectedModels = models.toSet()
                                    )
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        policyRefreshJob = job
        job.start()
    }

    /**
     * Synchronise les streams en cours avec la liste actuelle (favoris × modèles
     * × intervalle).
     *
     * Quand on entre dans cette fonction, les streams peuvent être désync :
     *   - Ville X retirée des favoris → on cancel son job et on purge son cache.
     *   - Ville Y ajoutée aux favoris → on lance un nouveau stream pour elle.
     *   - Les modèles ou l'intervalle ont changé → on relance TOUS les streams
     *     avec la nouvelle config.
     *
     * ─── Optimisation vs version précédente ────────────────────────────────
     * L'ancien code faisait un cancel+relaunch de TOUS les streams à chaque
     * appel, même si les modèles n'avaient pas bougé. Concrètement : ajouter
     * une nouvelle ville à la liste des favoris relançait la fetch des N-1
     * autres villes qui étaient déjà en cours de streaming — coût inutile
     * en CPU/network.
     *
     * Maintenant :
     *   - Si les modèles ET l'intervalle N'ONT PAS CHANGÉ depuis le dernier
     *     appel, on ne cancel QUE les streams des villes retirées et on
     *     lance UNIQUEMENT des streams pour les villes ajoutées. Les autres
     *     continuent leur vie.
     *   - Sinon, on refait le cancel-all comme avant : la nouvelle config
     *     s'applique à tous les streams.
     */
    private fun loadUv(city: City) {
        viewModelScope.launch {
            val uv = runSuspendCatching { uvIndexRepository.get(city) }.getOrNull()
            // A rename during an in-flight fetch is harmless; a location change
            // must never let the old city's result overwrite the new one.
            val current = favoriteCitiesById[city.id]
            if (uv != null && current != null &&
                current.latitude == city.latitude && current.longitude == city.longitude
            ) {
                uvById.update { it + (city.id to uv) }
            }
        }
    }

    private fun syncStreams(
        cities: List<City>,
        models: List<WeatherModel>,
        interval: RefreshInterval
    ) {
        favoriteCitiesById = cities.associateBy(City::id)
        val currentIds = favoriteCitiesById.keys
        // Only first presentation or a real coordinate change requests UV.
        // Renaming a favorite, changing weather models or refreshing the forecast
        // does not restart the UV lookup. The shared repository handles its TTL.
        cities.forEach { city ->
            val location = city.latitude to city.longitude
            if (requestedUvLocations[city.id] != location) {
                requestedUvLocations[city.id] = location
                // Do not show UV belonging to the old location while loading.
                uvById.update { it - city.id }
                loadUv(city)
            }
        }
        requestedUvLocations.keys.retainAll(currentIds)
        uvById.update { it.filterKeys(currentIds::contains) }

        // 1. Cancel les streams pour les villes retirées + purge cache. On le
        //    fait TOUJOURS, indépendamment du path d'optimisation ci-dessous.
        (streamJobs.keys + initializedCityIds).filter { it !in currentIds }.forEach { id ->
            streamJobs.remove(id)?.cancel()
            retryJobs.remove(id)?.cancel()
            initializedCityIds.remove(id)
            forecastsById.update { it - id }
            rawForecastsById.update { it - id }
            appliedConfigGenerationByCity.remove(id)
            appliedRequestedModelsByCity.remove(id)
            clearVigilanceTracking(id)
        }

        syncVigilance(cities)

        val config = models to interval
        val configChanged = lastStreamConfig?.let { it != config } ?: true

        // 2. Si les modèles OU l'intervalle ont changé (ou premier appel), on
        //    cancel TOUS les streams restants pour tout relancer avec la
        //    nouvelle config. Sinon on garde les streams existants et on ne
        //    lance que ceux des villes nouvellement ajoutées.
        //
        //    L'intervalle affecte `maxCacheAgeMs` au démarrage du stream : on
        //    relance donc immédiatement pour appliquer le nouveau seuil.
        if (configChanged) {
            streamConfigGeneration += 1L
            policyRefreshJob?.cancel()
            manualRefreshJob?.cancel()
            retryJobs.values.forEach { it.cancel() }
            retryJobs.clear()
            streamJobs.values.forEach { it.cancel() }
            streamJobs.clear()
            initializedCityIds.clear()
        }

        // 3. Lance les streams manquants (ceux qui n'ont pas de job actif).
        //    Si modelsChanged=true, streamJobs est vide → on lance pour toutes
        //    les villes. Si modelsChanged=false, on ne lance que pour les
        //    nouvelles.
        val maxCacheAgeMs = interval.maxCacheAgeMs
        val expectedGeneration = streamConfigGeneration
        val expectedModels = models.toSet()
        cities.forEach { city ->
            if (city.id !in initializedCityIds) {
                initializedCityIds += city.id
                val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
                    val ownJob = coroutineContext[Job]
                    var completedNormally = false
                    try {
                        forecastRepository
                            .getCityForecastStream(
                                city = city,
                                models = models,
                                maxCacheAgeMs = maxCacheAgeMs
                            )
                            .collect { result ->
                                applyForecastResult(
                                    city = city,
                                    result = result,
                                    expectedConfigGeneration = expectedGeneration,
                                    expectedModels = expectedModels
                                )
                            }
                        completedNormally = true
                    } catch (cancellation: kotlinx.coroutines.CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        // Une dépendance locale ou un calcul inattendu ne doit pas
                        // laisser cette carte indéfiniment en Loading. Une carte
                        // déjà chargée reste affichée, comme pour une erreur réseau.
                        android.util.Log.w(
                            "MeteoCompare/CityList",
                            "Forecast stream failed for city=${city.id}",
                            error
                        )
                        forecastsById.update { states ->
                            when {
                                expectedGeneration != streamConfigGeneration -> states
                                city.id !in favoriteCitiesById -> states
                                states[city.id] is ForecastState.Loaded -> states
                                else -> states + (
                                    city.id to ForecastState.Error(
                                        messageRes = R.string.error_unknown
                                    )
                                )
                            }
                        }
                    } finally {
                        // La fin normale est mémorisée : ce stream fini ne doit
                        // pas être relancé lors d'un simple ajout de favori.
                        // Une exception inattendue autorise en revanche un retry
                        // à la prochaine émission de configuration.
                        if (streamJobs[city.id] === ownJob) {
                            if (!completedNormally) initializedCityIds.remove(city.id)
                            streamJobs.remove(city.id)
                        }
                    }
                }
                streamJobs[city.id] = job
                job.start()
            }
        }

        lastStreamConfig = config
    }

    // ─── Actions utilisateur ────────────────────────────────────────────────

    // The pending immutable snapshot survives configuration changes in this ViewModel.
    // Never re-read the city's forecast after the document picker returns.
    private var pendingExport: ForecastState.Loaded? = null
    private var exportJob: Job? = null

    fun prepareForecastExport(
        cityId: String,
        displayed: ForecastState.Loaded? = forecastsById.value[cityId] as? ForecastState.Loaded
    ): String? {
        if (pendingExport != null || exportJob?.isActive == true) {
            _actionFeedback.trySend(AppToastEvent.info(R.string.forecast_export_busy))
            return null
        }
        val loaded = displayed
        val snapshot = loaded?.exportSnapshot
        if (loaded == null || snapshot == null || snapshot.forecast.city.id != cityId || loaded.calculatedAt == null) {
            _actionFeedback.trySend(AppToastEvent.error(R.string.forecast_export_unavailable))
            return null
        }
        pendingExport = loaded
        return ForecastDiagnosticExport.fileName(snapshot.forecast.city.name, loaded.calculatedAt)
    }

    fun onForecastExportPickerError() {
        pendingExport = null
        _actionFeedback.trySend(AppToastEvent.error(R.string.forecast_export_error))
    }

    fun completeForecastExport(uri: Uri?) {
        val loaded = pendingExport
        pendingExport = null
        if (uri == null) return // user cancelled the document picker
        if (loaded == null) {
            _actionFeedback.trySend(AppToastEvent.error(R.string.forecast_export_unavailable))
            return
        }
        exportJob = viewModelScope.launch {
            _actionFeedback.send(AppToastEvent.info(R.string.forecast_export_busy))
            try {
                val document = withContext(computationDispatcher) {
                    val snapshot = checkNotNull(loaded.exportSnapshot)
                    val now = checkNotNull(loaded.calculatedAt)
                    val context = snapshot.engineContext
                    // The two calibrated engines consume the same profiles. Reuse the
                    // exact displayed profiles when available; otherwise read local Room
                    // once, only for this export. No forecast refresh or network call.
                    val calibrated = if (context.engine == ForecastEngine.ADAPTIVE ||
                        context.engine == ForecastEngine.CALIBRATION) context
                    else engineContextProvider.build(snapshot.forecast, ForecastEngine.ADAPTIVE, now)
                    ForecastDiagnosticExport.build(
                        loaded = loaded,
                        calibratedContext = calibrated,
                        exportedAt = clock.instant(),
                        appVersion = BuildConfig.VERSION_NAME,
                        confidenceCalculator = confidenceCalculator,
                        cachedHistory = historicalWeatherRepository.get().cachedExport(snapshot.forecast.city)
                    ).toString()
                }
                withContext(Dispatchers.IO) {
                    val stream = appContext.contentResolver.openOutputStream(uri, "wt")
                        ?: error("Document provider did not return an output stream")
                    stream.bufferedWriter(Charsets.UTF_8).use { it.write(document) }
                }
                _actionFeedback.send(AppToastEvent.success(R.string.forecast_export_success))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("MeteoCompare/Home", "Unable to export forecast diagnostics", error)
                _actionFeedback.send(AppToastEvent.error(R.string.forecast_export_error))
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun onAddCity(city: City) {
        viewModelScope.launch {
            val added = runSuspendCatching { cityRepository.addFavorite(city) }
            if (added.isFailure) {
                _actionFeedback.send(AppToastEvent.error(R.string.toast_city_add_error, city.name))
                return@launch
            }

            // Vérification immédiate à l'ajout : ne pas attendre la prochaine émission
            // DataStore/synchronisation des cards. Aucun appel n'est lancé hors France.
            if (city.isFrenchLocation) {
                launchVigilanceCheck(city, forceRefresh = true)
            } else {
                clearVigilanceTracking(city.id)
            }
            _searchQuery.value = ""
            _actionFeedback.send(AppToastEvent.success(R.string.toast_city_added, city.name))
        }
    }

    fun onStartupCityToggled(cityId: String, enabled: Boolean) {
        viewModelScope.launch {
            runSuspendCatching { cityRepository.setStartupCity(cityId, enabled) }
                .onFailure { _actionFeedback.send(AppToastEvent.error(R.string.toast_action_error)) }
        }
    }

    fun onRemoveCity(cityId: String) {
        viewModelScope.launch {
            val removedCity = favoriteCitiesById[cityId]
                ?: runSuspendCatching {
                    cityRepository.observeFavorites().first().firstOrNull { it.id == cityId }
                }.getOrNull()
            val vigilanceDepartment = (removedCity?.departmentCode
                ?: vigilanceById.value[cityId]?.department)
                ?.trim()
                ?.uppercase()
                ?.takeIf { it.isNotEmpty() }

            val removed = runSuspendCatching { cityRepository.removeFavorite(cityId) }
            if (removed.isFailure) {
                _actionFeedback.send(AppToastEvent.error(R.string.toast_city_remove_error))
                return@launch
            }

            // Une ville supprimée ne doit pas rester suivie silencieusement par
            // les notifications. La mise à jour atomique évite aussi le cas où
            // le dernier ID obsolète maintiendrait des workers sans ville réelle.
            var notificationCleanupFailed = false
            runSuspendCatching {
                userPreferences.updateNotificationSettings { settings ->
                    settings.copy(cityIds = settings.cityIds - cityId)
                }
            }.onSuccess { notificationSettings ->
                runCatching {
                    WeatherNotificationScheduler.reschedule(
                        appContext,
                        notificationSettings,
                        kickAlertsImmediately = false
                    )
                }.onFailure { error ->
                    notificationCleanupFailed = true
                    android.util.Log.w(
                        "MeteoCompare/Notif",
                        "Unable to reschedule notifications after removing city=$cityId",
                        error
                    )
                }
            }.onFailure { error ->
                notificationCleanupFailed = true
                android.util.Log.w(
                    "MeteoCompare/Notif",
                    "Unable to remove city=$cityId from notification settings",
                    error
                )
            }

            // Nettoyage explicite après la suppression utilisateur. Une émission
            // DataStore vide transitoire ne doit jamais effacer le cache météo.
            runSuspendCatching { forecastRepository.clearCacheForCity(cityId) }
                .onFailure { error ->
                    android.util.Log.w(
                        "MeteoCompare/CityList",
                        "Unable to clear forecast cache for city=$cityId",
                        error
                    )
                }
            runSuspendCatching { marineRepository.clear(cityId) }
                .onFailure { error ->
                    android.util.Log.w(
                        "MeteoCompare/CityList",
                        "Unable to clear marine cache for city=$cityId",
                        error
                    )
                }
            clearVigilanceTracking(cityId)
            // Le repository Vigilance vérifie les favoris restants avant toute purge :
            // le cache départemental partagé est conservé tant qu'une autre ville du
            // même département (ou un favori FR legacy non encore résolu) subsiste.
            if (vigilanceDepartment != null) {
                runSuspendCatching {
                    vigilanceRepository.clearCacheForDepartment(vigilanceDepartment)
                }.onFailure { error ->
                    android.util.Log.w(
                        "MeteoCompare/CityList",
                        "Unable to clear vigilance cache for department=$vigilanceDepartment",
                        error
                    )
                }
            }
            _actionFeedback.send(
                if (notificationCleanupFailed) {
                    AppToastEvent.warning(R.string.toast_city_removed_notification_warning)
                } else {
                    removedCity?.let { AppToastEvent.success(R.string.toast_city_removed, it.name) }
                        ?: AppToastEvent.success(R.string.toast_city_removed_generic)
                }
            )
        }
    }

    /** Active le mode côtier après validation du point marin, ou rafraîchit le cache existant. */
    fun onMarineAction(city: City) {
        if (city.id in marineLoadingIds.value) return
        viewModelScope.launch {
            marineLoadingIds.update { it + city.id }
            try {
                runSuspendCatching {
                    when (val result = marineRepository.getMarine(city, forceRefresh = true)) {
                        is ApiResult.Success -> {
                            if (!result.data.coastal) {
                                _marineFeedback.send(MarineFeedback.NotCoastal)
                            } else {
                                syncVigilance(listOf(city.copy(marineEnabled = true)))
                                if (!city.marineEnabled) {
                                    cityRepository.setMarineEnabled(city.id, true)
                                    _marineFeedback.send(MarineFeedback.Enabled)
                                } else {
                                    _marineFeedback.send(MarineFeedback.Refreshed)
                                }
                            }
                        }
                        is ApiResult.Error -> _marineFeedback.send(MarineFeedback.Error(result.message))
                    }
                }.onFailure {
                    _actionFeedback.send(AppToastEvent.error(R.string.toast_action_error))
                }
            } finally {
                marineLoadingIds.update { it - city.id }
            }
        }
    }

    fun onRetry(city: City) {
        if (retryJobs[city.id]?.isActive == true) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val ownJob = coroutineContext[Job]
            val previous = forecastsById.value[city.id]
            try {
                runSuspendCatching {
                    forecastsById.update { it + (city.id to ForecastState.Loading) }
                    val models = userPreferences.observeEnabledModels().first()
                    val expectedGeneration = streamConfigGeneration
                    val result = forecastRepository.refreshCityForecast(city, models = models)
                    val appliedState = applyForecastResult(
                        city = city,
                        result = result,
                        expectedConfigGeneration = expectedGeneration,
                        expectedModels = models.toSet()
                    )
                    // La Vigilance est un enrichissement secondaire : une panne
                    // de ce chemin ne doit jamais annuler un forecast réussi ni
                    // transformer son toast de succès en erreur générique.
                    runSuspendCatching {
                        refreshVigilance(city, forceRefresh = true)
                    }.onFailure { error ->
                        android.util.Log.w(
                            "MeteoCompare/CityList",
                            "Vigilance retry failed for city=${city.id}",
                            error
                        )
                    }
                    when {
                        result is ApiResult.Error -> _actionFeedback.send(
                            AppToastEvent.error(R.string.refresh_error, result.message)
                        )
                        appliedState is ForecastState.Loaded -> _actionFeedback.send(
                            AppToastEvent.success(R.string.toast_city_refresh_success, city.name)
                        )
                        appliedState is ForecastState.Error -> _actionFeedback.send(
                            AppToastEvent.error(
                                appliedState.messageRes ?: R.string.toast_action_error
                            )
                        )
                    }
                }.onFailure {
                    forecastsById.update { current ->
                        if (previous == null) current - city.id
                        else current + (city.id to previous)
                    }
                    _actionFeedback.send(AppToastEvent.error(R.string.toast_action_error))
                }
            } finally {
                if (retryJobs[city.id] === ownJob) retryJobs.remove(city.id)
            }
        }
        retryJobs[city.id] = job
        job.start()
    }

    /** Revalidate queued alert requests after waiting for a concurrency slot. */
    private suspend fun shouldRefreshStaleCity(city: City): Boolean {
        if (userPreferences.observeRefreshInterval().first() != RefreshInterval.MANUAL) return false
        val stillFavorite = cityRepository.observeFavorites().first().any {
            it.id == city.id && it.latitude == city.latitude && it.longitude == city.longitude
        }
        return stillFavorite && hasStaleForecast(city, rawForecastsById.value, clock.instant())
    }

    /** Pull-to-refresh : force le réseau pour toutes les villes en parallèle. */
    fun onRefreshAll() = refreshCities(staleOnly = false)

    /** Alert action: same manual job and repository protections as pull-to-refresh. */
    fun onRefreshStaleCities() = refreshCities(staleOnly = true)

    private fun refreshCities(staleOnly: Boolean) {
        if (manualRefreshJob?.isActive == true) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            _isRefreshing.value = true
            try {
                // L'index maintenu par syncStreams est la source de vérité.
                // uiState est WhileSubscribed et peut être momentanément en
                // retard quand un favori vient d'être ajouté ou supprimé.
                // DataStore location updates can precede syncStreams. Read the latest
                // favorites rather than forcing a fetch for the previous GPS cell.
                val favorites = cityRepository.observeFavorites().first()
                if (staleOnly && userPreferences.observeRefreshInterval().first() != RefreshInterval.MANUAL) {
                    return@launch
                }
                val cities = if (staleOnly) {
                    val now = clock.instant()
                    favorites.filter { hasStaleForecast(it, rawForecastsById.value, now) }
                } else favorites
                val models = userPreferences.observeEnabledModels().first()
                val expectedGeneration = streamConfigGeneration
                val limiter = Semaphore(MAX_CONCURRENT_CITY_REFRESHES)
                val results = supervisorScope {
                    cities.map { city ->
                        async {
                            limiter.withPermit {
                                if (staleOnly && !shouldRefreshStaleCity(city)) {
                                    return@withPermit emptyList<ApiResult<CityForecast>?>()
                                }
                                listOf(runSuspendCatching {
                                    val result = if (staleOnly) {
                                        forecastRepository.refreshStaleCityForecast(city, models)
                                    } else {
                                        forecastRepository.refreshCityForecast(city, models)
                                    }
                                    applyForecastResult(
                                        city = city,
                                        result = result,
                                        expectedConfigGeneration = expectedGeneration,
                                        expectedModels = models.toSet()
                                    )
                                    runSuspendCatching {
                                        // The alert targets outdated forecasts, not an unrelated
                                        // forced download of official vigilance data.
                                        refreshVigilance(city, forceRefresh = !staleOnly)
                                    }.onFailure { error ->
                                        android.util.Log.w(
                                            "MeteoCompare/CityList",
                                            "Vigilance refresh failed for city=${city.id}",
                                            error
                                        )
                                    }
                                    result
                                }.getOrNull())
                            }
                        }
                    }.awaitAll().flatten()
                }
                val errors = results.filterIsInstance<ApiResult.Error>()
                val failedCount = errors.size + results.count { it == null }
                when {
                    results.isEmpty() -> Unit
                    failedCount == 0 -> _actionFeedback.send(
                        AppToastEvent.success(R.string.toast_refresh_all_success)
                    )
                    failedCount == results.size -> {
                        val firstMessage = errors.firstOrNull()?.message
                        _actionFeedback.send(
                            if (firstMessage != null) {
                                AppToastEvent.error(R.string.toast_refresh_all_error, firstMessage)
                            } else {
                                AppToastEvent.error(R.string.toast_action_error)
                            }
                        )
                    }
                    else -> _actionFeedback.send(
                        AppToastEvent.warning(R.string.toast_refresh_all_partial)
                    )
                }
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                android.util.Log.w(
                    "MeteoCompare/CityList",
                    "Global forecast refresh failed",
                    error
                )
                _actionFeedback.send(AppToastEvent.error(R.string.toast_action_error))
            } finally {
                _isRefreshing.value = false
            }
        }
        manualRefreshJob = job
        job.start()
    }

    private fun syncVigilance(cities: List<City>) {
        cities.forEach { city ->
            if (!city.isFrenchLocation) {
                clearVigilanceTracking(city.id)
                return@forEach
            }
            launchVigilanceCheck(city, forceRefresh = false)
        }
    }

    private fun launchVigilanceCheck(city: City, forceRefresh: Boolean) {
        if (!city.isFrenchLocation) {
            clearVigilanceTracking(city.id)
            return
        }
        val includeCoast = includeCoastForVigilance(city)
        val previousMode = vigilanceCoastModeById[city.id]
        val existingJob = vigilanceJobs[city.id]
        if (!forceRefresh && previousMode == includeCoast && existingJob?.isActive == true) {
            return
        }

        vigilanceJobs.remove(city.id)?.cancel()
        vigilanceCoastModeById[city.id] = includeCoast
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val ownJob = coroutineContext[Job]
            try {
                refreshVigilance(city, forceRefresh = forceRefresh)
            } finally {
                if (vigilanceJobs[city.id] === ownJob) {
                    vigilanceJobs.remove(city.id)
                }
            }
        }
        vigilanceJobs[city.id] = job
        job.start()
    }

    private fun clearVigilanceTracking(cityId: String) {
        vigilanceJobs.remove(cityId)?.cancel()
        vigilanceCoastModeById.remove(cityId)
        vigilanceById.update { it - cityId }
    }

    private fun includeCoastForVigilance(city: City): Boolean = city.marineEnabled

    private suspend fun refreshVigilance(city: City, forceRefresh: Boolean) {
        if (!city.isFrenchLocation) {
            clearVigilanceTracking(city.id)
            return
        }
        val includeCoast = includeCoastForVigilance(city)
        when (val result = vigilanceRepository.getVigilance(city, includeCoast, forceRefresh)) {
            is ApiResult.Success -> {
                val data = result.data
                vigilanceById.update { current ->
                    if (data != null && data.activeAlerts.isNotEmpty()) current + (city.id to data)
                    else current - city.id
                }
            }
            is ApiResult.Error -> Unit // La vigilance enrichit la météo sans bloquer la card principale.
        }
    }

    // ─── Helpers ────────────────────────────────────────────────────────────

    /**
     * Calcule puis applique un résultat avec une comparaison atomique de
     * fraîcheur. La comparaison finale dans StateFlow est indispensable : un
     * calcul de CityCard plus ancien peut finir après un refresh plus récent.
     */
    private suspend fun applyForecastResult(
        city: City,
        result: ApiResult<CityForecast>,
        expectedConfigGeneration: Long? = null,
        expectedModels: Set<WeatherModel>? = null
    ): ForecastState? {
        if (expectedConfigGeneration != null &&
            expectedConfigGeneration != streamConfigGeneration
        ) return null

        val mapped = toForecastState(result)
        // Le calcul quitte Main. Une préférence peut donc changer pendant ce
        // temps et annuler le stream qui a fourni [result]. Son résultat déjà
        // en cours ne doit pas revenir polluer la nouvelle configuration.
        if (expectedConfigGeneration != null &&
            expectedConfigGeneration != streamConfigGeneration
        ) return null

        val currentBefore = forecastsById.value[city.id] as? ForecastState.Loaded
        val isFirstForConfiguration = expectedConfigGeneration != null &&
            appliedConfigGenerationByCity[city.id] != expectedConfigGeneration
        val isModelSelectionTransition = isFirstForConfiguration &&
            expectedModels != null &&
            (appliedRequestedModelsByCity[city.id]?.let { it != expectedModels }
                ?: (currentBefore != null && currentBefore.sourceModels != expectedModels))

        if (result is ApiResult.Success) {
            rawForecastsById.update { current ->
                if (expectedConfigGeneration != null &&
                    expectedConfigGeneration != streamConfigGeneration
                ) return@update current
                if (city.id !in favoriteCitiesById) return@update current
                val previous = current[city.id]
                val previousAt = previous?.fetchedAt
                val incomingAt = result.data.fetchedAt
                val isOlder = previousAt != null &&
                    (incomingAt == null || incomingAt.isBefore(previousAt))
                if (isOlder && !isModelSelectionTransition) current
                else current + (city.id to result.data)
            }
        }
        forecastsById.update { states ->
            if (expectedConfigGeneration != null &&
                expectedConfigGeneration != streamConfigGeneration
            ) return@update states
            if (city.id !in favoriteCitiesById) return@update states

            val current = states[city.id]
            when {
                // Une erreur de refresh ne détruit jamais une carte déjà chargée.
                mapped is ForecastState.Error && current is ForecastState.Loaded -> states

                mapped is ForecastState.Loaded && current is ForecastState.Loaded -> {
                    val incomingAt = mapped.fetchedAt
                    val currentAt = current.fetchedAt
                    val isOlder = currentAt != null &&
                        (incomingAt == null || incomingAt.isBefore(currentAt))
                    val isSameVersion = currentAt != null &&
                        incomingAt == currentAt &&
                        current.sourceModels == mapped.sourceModels
                    if ((isOlder && !isModelSelectionTransition) ||
                        (isSameVersion && !isModelSelectionTransition)
                    ) {
                        states
                    } else {
                        states + (city.id to mapped)
                    }
                }

                else -> states + (city.id to mapped)
            }
        }
        if (result is ApiResult.Success &&
            expectedConfigGeneration != null &&
            expectedConfigGeneration == streamConfigGeneration &&
            city.id in favoriteCitiesById
        ) {
            appliedConfigGenerationByCity[city.id] = expectedConfigGeneration
            if (expectedModels != null) {
                appliedRequestedModelsByCity[city.id] = expectedModels
            }
        }
        return mapped
    }

    /**
     * Aligne l'instant de présentation sur la journée exposée par une réponse
     * Open-Meteo fraîche lorsque l'horloge Android est manifestement hors de la
     * fenêtre reçue (cas typique d'un émulateur restauré depuis un snapshot).
     *
     * Open-Meteo construit la fenêtre Forecast à partir de 00:00 « today » dans
     * le fuseau demandé. Si le device affirme être plusieurs jours avant/après,
     * utiliser son LocalDate brut transforme une réponse réseau valide en
     * `forecast_error_no_today`. On conserve l'heure locale du device et on ne
     * corrige que la composante date, uniquement pour une donnée très récente.
     * Un vieux cache reste donc refusé comme prévision du jour.
     */
    private fun alignPresentationNowToFreshForecast(
        forecast: CityForecast,
        rawNow: Instant,
        zone: java.time.ZoneId
    ): Instant {
        val availableDates = forecast.seriesByModel.values
            .asSequence()
            .flatMap { it.daily.dates.asSequence() }
            .distinct()
            .sorted()
            .toList()
        if (availableDates.isEmpty()) return rawNow

        val deviceDate = rawNow.atZone(zone).toLocalDate()
        if (deviceDate in availableDates) return rawNow

        val fetchedAt = forecast.fetchedAt ?: return rawNow
        val ageMs = kotlin.math.abs(rawNow.toEpochMilli() - fetchedAt.toEpochMilli())
        if (ageMs > MAX_FRESH_FORECAST_CLOCK_ALIGNMENT_AGE_MS) return rawNow

        // La première date de la fenêtre Forecast est le « today » de l'API.
        val apiToday = availableDates.first()
        val dayShift = apiToday.toEpochDay() - deviceDate.toEpochDay()
        if (dayShift == 0L) return rawNow

        val aligned = rawNow.atZone(zone).plusDays(dayShift).toInstant()
        if (BuildConfig.DEBUG) {
            android.util.Log.w(
                "MeteoCompare/CityList",
                "Device/API date mismatch for city=${forecast.city.id}: " +
                    "deviceDate=$deviceDate apiToday=$apiToday " +
                    "range=${availableDates.first()}..${availableDates.last()} " +
                    "timezone=${forecast.city.timezone}; aligning presentation clock"
            )
        }
        return aligned
    }

    private suspend fun toForecastState(
        result: ApiResult<CityForecast>,
        engineOverride: ForecastEngine? = null,
        calculationNow: Instant = clock.instant()
    ): ForecastState = withContext(computationDispatcher) { when (result) {
        is ApiResult.Success -> {
            // Le repository complète le fuseau depuis `timezone=auto` si un
            // favori legacy ne l'avait pas. Utiliser la ville du forecast évite
            // alors de retomber à tort sur UTC pour la Home.
            val forecastCity = result.data.city
            val zone = resolveZoneOrUtc(forecastCity.timezone)
            val now = alignPresentationNowToFreshForecast(
                forecast = result.data,
                rawNow = calculationNow,
                zone = zone
            )
            val today = now.atZone(zone).toLocalDate()
            val hasToday = result.data.seriesByModel.values.any { today in it.daily.dates }
            if (hasToday) {
                // Ne construit le contexte moteur que lorsqu'une journée exploitable
                // existe réellement. Un succès HTTP partiel/sans `daily` doit
                // pouvoir être classé immédiatement en erreur de présentation,
                // sans dépendre de Room/calibration ni d'un moteur avancé.
                val engine = engineOverride ?: userPreferences.observeForecastEngine().first()
                val engineContext = engineContextProvider.build(result.data, engine, now)
                // ─── Sunrise/sunset : API Open-Meteo en priorité ───────────
                // Les heures astronomiques sont demandées dans le même appel
                // forecast. Le calcul NOAA local reste uniquement un secours
                // pour un ancien cache ou une réponse partielle.

                val sunriseFromApi = result.data.seriesByModel.values
                    .asSequence()
                    .mapNotNull { series ->
                        val index = series.daily.indexOfDate(today)
                        if (index < 0) null else series.daily.sunrise.getOrNull(index)
                    }
                    .firstOrNull()
                val sunsetFromApi = result.data.seriesByModel.values
                    .asSequence()
                    .mapNotNull { series ->
                        val index = series.daily.indexOfDate(today)
                        if (index < 0) null else series.daily.sunset.getOrNull(index)
                    }
                    .firstOrNull()
                val fallbackSun = if (sunriseFromApi == null || sunsetFromApi == null) {
                    com.meteocompare.app.domain.util.SolarTimes.compute(
                        latitude = forecastCity.latitude,
                        longitude = forecastCity.longitude,
                        date = today,
                        zone = zone
                    )
                } else {
                    null
                }
                val sunrise = sunriseFromApi?.atZone(zone)?.toLocalTime() ?: fallbackSun?.sunrise
                val sunset = sunsetFromApi?.atZone(zone)?.toLocalTime() ?: fallbackSun?.sunset

                val miniForecast = ForecastAggregates.next24h(
                    forecast = result.data,
                    now = now,
                    includeConditions = true,
                    engineContext = engineContext
                )
                val sunshineWindows = mutableMapOf<java.time.LocalDate, com.meteocompare.app.domain.util.ForecastSolarWindow>()
                val hourlySunshine = miniForecast.cloudCoverPercents.mapIndexed { offset, clouds ->
                    val instant = miniForecast.startInstant.plusSeconds(offset * 3_600L)
                    val date = instant.atZone(zone).toLocalDate()
                    val window = sunshineWindows.getOrPut(date) {
                        forecastSolarWindow(result.data, date)
                    }
                    estimatedHourlySunshineDetailsFromModels(result.data, instant, window, clouds)
                }
                val scenarios = WeatherScenarioBuilder.next12h(result.data, now)
                ForecastState.Loaded(
                    today = confidenceCalculator.dayConfidence(result.data, today, engineContext),
                    currentTemp = confidenceCalculator.currentTemperature(result.data, now, engineContext),
                    apparentTemp = confidenceCalculator.currentApparentTemperature(result.data, now, engineContext),
                    currentDewPointC = ForecastConsensus.continuous(
                        result.data.seriesByModel.mapNotNull { (model, series) ->
                            val hour = miniForecast.startInstant
                            val index = series.hourly.indexOfTimestamp(hour)
                            series.hourly.dewPoint2m.getOrNull(index)?.takeIf(Double::isFinite)?.let {
                                ForecastConsensus.Entry(model, it)
                            }
                        }, tightStdDev = 0.5, wideStdDev = 3.0
                    ).central,
                    currentCondition = miniForecast.conditions.firstOrNull(),
                    currentConditionDecision = miniForecast.conditionDiagnostics.firstOrNull(),
                    currentCloudCover = confidenceCalculator.currentCloudCover(result.data, now, engineContext),
                    fetchedAt = result.data.fetchedAt,
                    calculatedAt = now,
                    sourceModels = result.data.seriesByModel.keys + result.data.errors.keys,
                    next24hTemps = miniForecast.temperatures,
                    next24hPrecipProb = miniForecast.precipitationProbabilities,
                    next24hPrecipMm = miniForecast.precipitationAmountsMm,
                    next24hConditions = miniForecast.conditions,
                    next24hConditionDiagnostics = miniForecast.conditionDiagnostics,
                    next24hSunshineHours = hourlySunshine.map { it?.hours },
                    next24hSunshineUncertain = hourlySunshine.mapIndexed { index, estimate ->
                        estimate?.isUncertain(true, miniForecast.cloudCoverPercents.getOrNull(index),
                            miniForecast.conditionDiagnostics.getOrNull(index)?.skyCondition ?: miniForecast.conditions.getOrNull(index)) == true
                    },
                    next12hScenarios = scenarios,
                    // L'agrégateur expose l'échéance réellement échantillonnée
                    // (ex. 13:00 à 12:56), donc le label ne peut plus dériver.
                    hourlyStartInstant = miniForecast.startInstant,
                    hourlyStartTime = miniForecast.startInstant
                        .atZone(zone)
                        .toLocalDateTime(),
                    sunrise = sunrise,
                    sunset = sunset,
                    windDirectionDeg = forecastDailyWindDirection(result.data, today),
                    exportSnapshot = HomeForecastExportSnapshot(result.data, engineContext)
                )
            } else {
                if (BuildConfig.DEBUG) {
                    val ranges = result.data.seriesByModel.entries.joinToString { (model, series) ->
                        val dates = series.daily.dates
                        if (dates.isEmpty()) "${model.apiKey}=empty"
                        else "${model.apiKey}=${dates.first()}..${dates.last()}"
                    }
                    android.util.Log.w(
                        "MeteoCompare/CityList",
                        "No daily forecast for presentationDate=$today " +
                            "city=${forecastCity.id} timezone=${forecastCity.timezone} " +
                            "fetchedAt=${result.data.fetchedAt} ranges=[$ranges]"
                    )
                }
                ForecastState.Error(messageRes = R.string.forecast_error_no_today)
            }
        }
        is ApiResult.Error -> ForecastState.Error(result.message)
    } }

    companion object {
        /** Évite de saturer CPU, sockets et quotas lorsqu'il y a beaucoup de favoris. */
        private const val MAX_CONCURRENT_CITY_REFRESHES = 3

        /**
         * Une correction de date n'est permise que sur une réponse/cache fraîche.
         * Au-delà, l'absence de la date locale signifie réellement que le cache
         * est périmé et doit rester présenté comme tel.
         */
        private const val MAX_FRESH_FORECAST_CLOCK_ALIGNMENT_AGE_MS = 6L * 60L * 60L * 1000L
    }
}

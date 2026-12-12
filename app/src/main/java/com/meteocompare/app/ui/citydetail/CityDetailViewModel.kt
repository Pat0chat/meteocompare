package com.meteocompare.app.ui.citydetail

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.await
import com.meteocompare.app.R
import com.meteocompare.app.core.network.ApiResult
import com.meteocompare.app.core.network.NetworkMonitor
import com.meteocompare.app.core.network.toUserMessage
import com.meteocompare.app.core.util.localDateIn
import com.meteocompare.app.core.util.runSuspendCatching
import com.meteocompare.app.data.worker.BiasRefreshScheduler
import com.meteocompare.app.data.worker.BiasHistoryRefreshState
import com.meteocompare.app.di.DefaultDispatcher
import com.meteocompare.app.domain.model.BiasSample
import com.meteocompare.app.domain.model.BiasVariable
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityDetailContentTab
import com.meteocompare.app.domain.model.CityDetailSection
import com.meteocompare.app.domain.model.CityDetailViewMode
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.UvForecast
import com.meteocompare.app.domain.model.ForecastDisplayHorizon
import com.meteocompare.app.domain.model.DayNormals
import com.meteocompare.app.domain.model.ForecastEngine
import com.meteocompare.app.domain.model.ModelBias
import com.meteocompare.app.domain.model.RefreshInterval
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.repository.BiasSampleRepository
import com.meteocompare.app.domain.repository.CityRepository
import com.meteocompare.app.domain.repository.ClimateNormalsRepository
import com.meteocompare.app.domain.repository.ForecastEvolutionRepository
import com.meteocompare.app.domain.repository.ForecastRepository
import com.meteocompare.app.domain.repository.MarineRepository
import com.meteocompare.app.domain.repository.UserPreferencesRepository
import com.meteocompare.app.domain.repository.VigilanceRepository
import com.meteocompare.app.domain.repository.UvIndexRepository
import com.meteocompare.app.domain.usecase.ComputeBiasUseCase
import com.meteocompare.app.domain.usecase.ComputeForecastEvolutionUseCase
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.domain.usecase.ForecastEngineContextProvider
import com.meteocompare.app.domain.util.forecastPresentationTicks
import com.meteocompare.app.domain.util.hasForecastPresentationChanged
import com.meteocompare.app.ui.navigation.Destinations
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Événement one-shot produit par une action de la page Détails.
 *
 * Différent du state (`isRefreshing`, `state`) : on veut afficher une notification
 * UNE seule fois par action et qu'elle disparaisse. Si on stockait ça dans
 * un StateFlow, un changement de configuration (rotation, dark mode toggle)
 * relancerait le toast — pas voulu.
 */
sealed interface RefreshFeedback {
    data object Success : RefreshFeedback
    data class Error(val message: String) : RefreshFeedback
    data object MarineRefreshed : RefreshFeedback
    data object MarineNotCoastal : RefreshFeedback
    data class MarineError(val message: String) : RefreshFeedback
    data object SettingsSaveError : RefreshFeedback
    data object BiasHistoryQueued : RefreshFeedback
    data object BiasHistoryError : RefreshFeedback
}

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class CityDetailViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    savedStateHandle: SavedStateHandle,
    private val cityRepository: CityRepository,
    private val forecastRepository: ForecastRepository,
    private val marineRepository: MarineRepository,
    private val vigilanceRepository: VigilanceRepository,
    private val networkMonitor: NetworkMonitor,
    private val climateNormalsRepository: ClimateNormalsRepository,
    private val confidenceCalculator: ConfidenceCalculator,
    private val userPreferences: UserPreferencesRepository,
    private val biasSampleRepository: BiasSampleRepository,
    private val computeBias: ComputeBiasUseCase,
    private val forecastEvolutionRepository: ForecastEvolutionRepository,
    private val computeForecastEvolution: ComputeForecastEvolutionUseCase,
    private val clock: Clock,
    @param:DefaultDispatcher private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val engineContextProvider: ForecastEngineContextProvider,
    private val uvIndexRepository: UvIndexRepository
) : ViewModel() {

    private val cityId: String = checkNotNull(
        savedStateHandle.get<String>(Destinations.CITY_DETAIL_ARG)
    )

    private val _state = MutableStateFlow<CityDetailUiState>(CityDetailUiState.Loading)
    val state: StateFlow<CityDetailUiState> = _state.asStateFlow()
    private val _uvForecast = MutableStateFlow<UvForecast?>(null)
    val uvForecast: StateFlow<UvForecast?> = _uvForecast.asStateFlow()

    /** Fuseau de la ville courante, source de vérité des fenêtres calendaires. */
    private val cityTimezone = MutableStateFlow<String?>(null)
    /** Horloge de présentation : avance sans impliquer de requête météo. */
    private val presentationNow = MutableStateFlow(clock.instant())

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isOnline = MutableStateFlow(true) // Wait for the shared, stabilized connectivity observer.
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _evolutionState = MutableStateFlow<ForecastEvolutionState>(ForecastEvolutionState.Idle)
    val evolutionState: StateFlow<ForecastEvolutionState> = _evolutionState.asStateFlow()

    private val _marineState = MutableStateFlow<MarineUiState>(MarineUiState.Idle)
    val marineState: StateFlow<MarineUiState> = _marineState.asStateFlow()
    private val _vigilanceState = MutableStateFlow<VigilanceUiState>(VigilanceUiState.Idle)
    val vigilanceState: StateFlow<VigilanceUiState> = _vigilanceState.asStateFlow()
    private var marineJob: Job? = null
    private var vigilanceJob: Job? = null
    private var evolutionJob: Job? = null
    private var policyRefreshJob: Job? = null
    private var manualRefreshJob: Job? = null
    private var evolutionRequestKey: String? = null
    private var forecastConfig: Pair<List<WeatherModel>, RefreshInterval>? = null
    private var forecastConfigGeneration: Long = 0L
    private var appliedForecastConfigGeneration: Long = 0L
    private var appliedForecastModels: Set<WeatherModel>? = null

    // Channel des feedbacks refresh — capacity 1 + DROP_OLDEST : si l'utilisateur
    // spam le bouton refresh, on ne fait que montrer le dernier résultat plutôt
    // que d'empiler 5 snackbars.
    private val _refreshFeedback = Channel<RefreshFeedback>(
        capacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val refreshFeedback: Flow<RefreshFeedback> = _refreshFeedback.receiveAsFlow()

    // Cache en mémoire des normales pour la ville courante. Évite de re-fetch
    // à chaque applyResult() qui s'exécute pour cache + fresh forecasts.
    private var loadedNormals: Map<Int, DayNormals>? = null

    // Sérialise cache, refresh local et refresh externe. Sans ce verrou, deux
    // calculs de confiance concurrents pouvaient lire le même ancien state puis
    // terminer dans l'ordre inverse et laisser la prévision la plus vieille.
    private val resultMutex = Mutex()

    // ── Suivi de biais : StateFlow composé depuis Room ────────────────────
    //
    // Structure : à chaque changement de la liste des modèles activés, on
    // (ré)abonne aux flows Room correspondants (un par (model, variable)),
    // on les combine, et on applique [computeBias] pour produire l'état
    // consommé par la screen.
    //
    // WhileSubscribed(5s) — le calcul repart quand un subscriber revient
    // dans les 5s, sinon on désabonne pour économiser (background app,
    // navigation vers une autre ville). 5s couvre les rotations et les
    // transitions courtes.
    //
    // État initial vide — l'UI n'affiche simplement pas de chip tant que
    // Room n'a pas émis. Aucun placeholder à gérer.
    val biasState: StateFlow<BiasScreenState> = combine(
        userPreferences.observeEnabledModels(),
        cityTimezone,
        presentationNow
    ) { models, timezone, now ->
        Triple(models, timezone, now.localDateIn(timezone))
    }
        .distinctUntilChanged()
        .flatMapLatest { (models, timezone, asOf) ->
            observeBiasScreenState(models, timezone, asOf)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = BiasScreenState.EMPTY
        )

    private val biasHistoryRequestPending = MutableStateFlow(false)
    private val biasHistoryRequestFailed = MutableStateFlow(false)
    val biasHistoryRefreshState: StateFlow<BiasHistoryRefreshState> = combine(
        flow { emitAll(BiasRefreshScheduler.observeManualRefresh(context)) }
            .catch { error ->
                android.util.Log.w("MeteoCompare/BiasWorker", "Unable to observe manual refresh", error)
                emit(BiasHistoryRefreshState.FAILED)
            },
        biasHistoryRequestPending,
        biasHistoryRequestFailed
    ) { workState, pending, failed ->
        when {
            pending -> BiasHistoryRefreshState.QUEUED
            workState.isActive -> workState
            failed -> BiasHistoryRefreshState.FAILED
            else -> workState
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BiasHistoryRefreshState.IDLE)

    /**
     * Sections repliées, persistées dans DataStore séparément pour cette ville.
     * Eagerly démarre la lecture dès la création du ViewModel afin de réduire le
     * bref affichage des sections ouvertes lors d'un retour dans l'application.
     */
    val collapsedSections: StateFlow<Set<CityDetailSection>> =
        userPreferences.observeCollapsedCityDetailSections(cityId)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = emptySet()
            )

    /** Dernier mode horaire/journalier choisi pour cette ville. */
    val detailViewMode: StateFlow<CityDetailViewMode> =
        userPreferences.observeCityDetailViewMode(cityId)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = CityDetailViewMode.DEFAULT
            )

    /** Dernier onglet de comparaison détaillée choisi pour cette ville. */
    val detailContentTab: StateFlow<CityDetailContentTab> =
        userPreferences.observeCityDetailContentTab(cityId)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = CityDetailContentTab.DEFAULT
            )

    val dailyRangesEnabled: StateFlow<Boolean> = userPreferences.observeDailyRangesEnabled()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setDailyRangesEnabled(enabled: Boolean) = persistDetailSetting {
        userPreferences.setDailyRangesEnabled(enabled)
    }

    init {
        observeConnectivity()
        observeExternalForecastUpdates()
        observeForecastEngineChanges()
        observePresentationTime()
        loadInitial()
    }

    /**
     * Recalcule les champs horaires depuis le forecast déjà chargé. Aucun
     * refresh réseau n'est nécessaire pour passer à la température, la
     * condition et la timeline de l'échéance suivante.
     */
    private fun observePresentationTime() {
        viewModelScope.launch {
            forecastPresentationTicks(clock).collect { now ->
                runSuspendCatching { recalculatePresentation(now) }
                    .onFailure { error ->
                        android.util.Log.w(
                            "MeteoCompare/CityDetail",
                            "Unable to update forecast presentation",
                            error
                        )
                    }
            }
        }
    }

    private suspend fun recalculatePresentation(now: Instant) {
        presentationNow.value = now
        resultMutex.withLock {
            val current = _state.value as? CityDetailUiState.Loaded
                ?: return@withLock
            if (!hasForecastPresentationChanged(
                    forecast = current.forecast,
                    previouslyCalculatedAt = current.calculatedAt,
                    now = now
                )
            ) return@withLock

            val engine = userPreferences.observeForecastEngine().first()
            val updated = buildLoadedState(
                forecast = current.forecast,
                engine = engine,
                normals = current.normals,
                calculationNow = now
            )
            _state.value = updated
            // Le garde interne évite tout travail si la fenêtre de dates est
            // inchangée ; à minuit il recharge la bonne vue.
            launchEvolutionLoad(updated.forecast)
        }
    }

    /**
     * Un changement de moteur recalcule le forecast déjà chargé sans refetch.
     * Les changements de l'historique de biais déclenchent le même recalcul :
     * le moteur Calibration/Adaptive profite alors immédiatement d'un bootstrap
     * ou du worker quotidien.
     */
    private fun observeForecastEngineChanges() {
        viewModelScope.launch {
            combine(userPreferences.observeForecastEngine(), biasState) { engine, bias ->
                // Seuls Calibration et Adaptatif dépendent de cet historique.
                // Les autres moteurs gardent leurs prévisions lors des émissions Room.
                engine to bias.takeIf {
                    engine == ForecastEngine.CALIBRATION || engine == ForecastEngine.ADAPTIVE
                }
            }
                .distinctUntilChanged()
                .collect { (engine, _) ->
                    runSuspendCatching { recalculateLoadedForecast(engine) }
                        .onFailure { error ->
                            android.util.Log.w(
                                "MeteoCompare/CityDetail",
                                "Unable to apply forecast engine change",
                                error
                            )
                        }
                }
        }
    }

    private suspend fun recalculateLoadedForecast(engine: ForecastEngine) = resultMutex.withLock {
        val current = _state.value as? CityDetailUiState.Loaded ?: return@withLock
        _state.value = buildLoadedState(current.forecast, engine, current.normals)
    }

    /** Met à jour la bannière hors connexion sans attendre un nouveau refresh. */
    private fun observeConnectivity() {
        viewModelScope.launch {
            networkMonitor.observeOnline().collect { online ->
                val wasOnline = _isOnline.value
                _isOnline.value = online
                if (online && !wasOnline) {
                    refreshIfStale()
                }
            }
        }
    }

    /**
     * Reçoit les refresh réussis lancés depuis la Home ou un autre composant.
     *
     * Le flux transporte directement le résultat déjà téléchargé : aucune
     * lecture Room supplémentaire et surtout aucune seconde requête réseau.
     * Le filtre par [cityId] empêche une mise à jour d'une autre CityCard de
     * recomposer cette page Détails.
     */
    private fun observeExternalForecastUpdates() {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            forecastRepository.observeForecastUpdates().collect { forecast ->
                if (forecast.city.id != cityId) return@collect
                runSuspendCatching { applyResult(ApiResult.Success(forecast)) }
                    .onFailure { error ->
                        android.util.Log.w(
                            "MeteoCompare/CityDetail",
                            "Unable to apply external forecast for city=$cityId",
                            error
                        )
                    }
            }
        }
    }

    /**
     * Compose les flows de samples Room en un [BiasScreenState] complet.
     *
     * Pour chacune des 3 variables : lance un [observeVariableBiasState]
     * dédié, puis combine les 3 en un [BiasScreenState] agrégé.
     */
    private fun observeBiasScreenState(
        models: List<WeatherModel>,
        timezone: String?,
        asOf: LocalDate
    ): Flow<BiasScreenState> {
        if (models.isEmpty()) return flowOf(BiasScreenState.EMPTY)
        return combine(
            observeVariableBiasState(models, BiasVariable.TEMPERATURE, timezone, asOf),
            observeVariableBiasState(models, BiasVariable.PRECIPITATION, timezone, asOf),
            observeVariableBiasState(models, BiasVariable.WIND_SPEED, timezone, asOf)
        ) { t, p, w -> BiasScreenState(temperature = t, precipitation = p, wind = w) }
    }

    /**
     * Compose les flows par modèle pour UNE variable. Chaque flow individuel
     * est `biasSampleRepository.observeSamples(...)` → `Flow<List<BiasSample>>`.
     *
     * Le combine émet dès qu'UN des flows amont change. Non-problematique
     * en pratique : Room ne re-émet que sur écriture dans la table, et les
     * écritures sont rares (bootstrap manuel ou cycle quotidien Previous Runs).
     * Coût par émission : quelques ms pour 7 modèles.
     */
    private fun observeVariableBiasState(
        models: List<WeatherModel>,
        variable: BiasVariable,
        timezone: String?,
        asOf: LocalDate
    ): Flow<VariableBiasState> {
        val perModelFlows: List<Flow<Pair<WeatherModel, List<BiasSample>>>> = models.map { model ->
            biasSampleRepository.observeSamples(
                cityId = cityId,
                model = model,
                variable = variable,
                asOf = asOf,
                timezone = timezone,
                windowDays = BIAS_WINDOW_DAYS
            ).map { samples -> model to samples }
        }
        return combine(perModelFlows) { pairs ->
            val historyByModel: Map<WeatherModel, List<BiasSample>> = pairs.toMap()
            val biasByModel: Map<WeatherModel, ModelBias?> = historyByModel.mapValues { (_, samples) ->
                computeBias(
                    variable = variable,
                    samples = samples,
                    asOf = asOf,
                    windowDays = BIAS_WINDOW_DAYS
                )
            }
            val yDomain = computeYDomain(historyByModel, variable)
            VariableBiasState(
                biasByModel = biasByModel,
                historyByModel = historyByModel,
                yDomainMin = yDomain?.first,
                yDomainMax = yDomain?.second
            )
        }.flowOn(computationDispatcher)
    }

    /**
     * Bornes de l'axe Y du sparkline pour une variable, calculées sur l'union
     * de toutes les valeurs (forecast + observation) de tous les modèles.
     *
     * Semantics par variable :
     *   - **Température** : marge symétrique de ±1° autour de la plage. Peut
     *     être négative (pas de plancher physique en °C).
     *   - **Précipitations** : plancher forcé à 0 (pas de pluie négative),
     *     plafond avec marge de +0.5 mm.
     *   - **Vent** : plancher forcé à 0 (vitesse scalaire), plafond +3 km/h.
     *
     * Retourne `null` si aucun sample n'existe encore → le sparkline ne
     * s'affichera pas (la sheet ne sera pas ouvrable non plus, faute de bias).
     */
    private fun computeYDomain(
        historyByModel: Map<WeatherModel, List<BiasSample>>,
        variable: BiasVariable
    ): Pair<Double, Double>? {
        val allValues = historyByModel.values.asSequence()
            .flatMap { samples -> samples.asSequence() }
            .flatMap { sequenceOf(it.forecast, it.observation) }
            .toList()
        if (allValues.isEmpty()) return null
        val min = allValues.min()
        val max = allValues.max()
        return when (variable) {
            BiasVariable.TEMPERATURE -> (min - 1.0) to (max + 1.0)
            BiasVariable.PRECIPITATION -> 0.0 to (max + 0.5)
            BiasVariable.WIND_SPEED -> 0.0 to (max + 3.0)
        }
    }

    /**
     * Chargement initial : utilise le stream cache+fresh.
     * Émet d'abord le cache si présent, puis le résultat réseau — SAUF si le
     * cache est plus récent que l'intervalle de rafraîchissement utilisateur,
     * auquel cas on n'émet QUE le cache (pas de requête réseau).
     *
     * ─── Économie batterie/data ─────────────────────────────────────────
     * Sans ce garde, chaque navigation vers l'écran détail déclenche une requête
     * batched vers Open-Meteo — même si l'utilisateur vient d'ouvrir
     * cette même ville 30 secondes plus tôt. Avec le seuil `maxCacheAgeMs`
     * égal à l'intervalle utilisateur, on saute complètement le fetch quand
     * le cache est encore frais. Pull-to-refresh continue de fonctionner
     * normalement — c'est un chemin séparé via `refresh()` qui bypasse ce
     * seuil (utilise `refreshCityForecast` sans seuil).
     */
    private fun loadUv(city: City) {
        viewModelScope.launch {
            val uv = runSuspendCatching { uvIndexRepository.get(city) }.getOrNull()
            if (uv != null) _uvForecast.value = uv
        }
    }

    private fun loadInitial() {
        viewModelScope.launch {
            try {
                val city = findCity() ?: run {
                    _state.value = CityDetailUiState.Error(
                        context.getString(R.string.city_not_found_in_favorites)
                    )
                    return@launch
                }
                cityTimezone.value = city.timezone
                loadUv(city)
                launchVigilanceLoad(city, forceRefresh = false)
                if (city.marineEnabled) launchMarineLoad(city, forceRefresh = false)

                // Les repères historiques sont indépendants du jeu de modèles météo,
                // mais leur premier calcul peut télécharger dix années d'archives.
                // On attend le premier forecast exploitable avant de les lancer afin
                // de donner la priorité au contenu principal et à sa première frame.
                var normalsStarted = false

                // La page peut rester vivante dans la back stack pendant un passage
                // par Settings. Modèles et intervalle doivent donc être observés,
                // pas seulement lus une fois au démarrage. distinctUntilChanged
                // évite toute relance lorsqu'une préférence sans rapport change.
                combine(
                    userPreferences.observeEnabledModels(),
                    userPreferences.observeRefreshInterval()
                ) { models, interval -> models to interval }
                    .distinctUntilChanged()
                    .flatMapLatest { (models, interval) ->
                        policyRefreshJob?.cancel()
                        manualRefreshJob?.cancel()
                        forecastConfig = models to interval
                        forecastConfigGeneration += 1L
                        val generation = forecastConfigGeneration
                        val maxCacheAgeMs = interval.maxCacheAgeMs
                        forecastRepository.getCityForecastStream(
                            city = city,
                            models = models,
                            forecastDays = ForecastDisplayHorizon.DETAIL_REQUEST_DAYS,
                            maxCacheAgeMs = maxCacheAgeMs
                        ).map { result -> Triple(generation, models.toSet(), result) }
                    }
                    .collect { (generation, models, result) ->
                        applyResult(
                            result = result,
                            expectedConfigGeneration = generation,
                            expectedModels = models
                        )
                        if (!normalsStarted && result is ApiResult.Success) {
                            normalsStarted = true
                            // Le forecast porte le fuseau réparé par Open-Meteo.
                            // Il doit aussi servir aux repères ERA5 pour les anciens
                            // favoris dont le timezone était absent/invalide.
                            launchNormalsLoad(result.data.city)
                        }
                    }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                android.util.Log.w(
                    "MeteoCompare/CityDetail",
                    "Initial forecast stream failed for city=$cityId",
                    error
                )
                if (_state.value !is CityDetailUiState.Loaded) {
                    _state.value = CityDetailUiState.Error(error.toUserMessage(context))
                }
            }
        }
    }

    /**
     * Resynchronisation silencieuse au retour au premier plan ou au retour
     * réseau. Le stream relit d'abord Room (un widget peut l'avoir mise à jour)
     * et ne télécharge que si le cache dépasse l'intervalle utilisateur.
     */
    fun refreshIfStale() {
        // TTL-aware UV revalidation, independent of the weather model refresh.
        (_state.value as? CityDetailUiState.Loaded)?.forecast?.city?.let(::loadUv)
        // La vue courante est recalculée depuis le cache même hors connexion.
        viewModelScope.launch { recalculatePresentation(clock.instant()) }
        // Vigilance et Mer / côte suivent leurs propres politiques de cache.
        // Un retour au premier plan doit donc les revalider indépendamment du
        // job forecast (qui peut déjà être actif ou être en mode MANUAL).
        viewModelScope.launch {
            findCity()?.let { city ->
                launchVigilanceLoad(city, forceRefresh = false)
                if (city.marineEnabled) launchMarineLoad(city, forceRefresh = false)
            }
        }
        // La relecture Room reste utile hors ligne ; seul le fetch HTTP est
        // bloqué plus bas par le repository et son NetworkMonitor.
        if (policyRefreshJob?.isActive == true) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val city = findCity() ?: return@launch
            val models = userPreferences.observeEnabledModels().first()
            val interval = userPreferences.observeRefreshInterval().first()
            val expectedConfig = models to interval
            val expectedGeneration = forecastConfigGeneration
            if (forecastConfig != expectedConfig) return@launch
            val maxCacheAgeMs = interval.maxCacheAgeMs
            runSuspendCatching {
                forecastRepository.getCityForecastStream(
                    city = city,
                    models = models,
                    forecastDays = ForecastDisplayHorizon.DETAIL_REQUEST_DAYS,
                    maxCacheAgeMs = maxCacheAgeMs
                ).collect { result ->
                    applyResult(
                        result = result,
                        expectedConfigGeneration = expectedGeneration,
                        expectedModels = models.toSet()
                    )
                }
            }
        }
        policyRefreshJob = job
        job.start()
    }

    /**
     * Enregistre immédiatement le nouvel état d'une section. Le repository
     * réémet ensuite [collapsedSections], ce qui devient la source de vérité UI.
     */
    fun setSectionExpanded(section: CityDetailSection, expanded: Boolean) {
        persistDetailSetting {
            userPreferences.setCityDetailSectionCollapsed(
                cityId = cityId,
                section = section,
                collapsed = !expanded
            )
        }
    }

    fun setDetailViewMode(mode: CityDetailViewMode) {
        persistDetailSetting {
            userPreferences.setCityDetailViewMode(cityId, mode)
        }
    }

    fun setDetailContentTab(tab: CityDetailContentTab) {
        persistDetailSetting {
            userPreferences.setCityDetailContentTab(cityId, tab)
        }
    }

    /** Centralise la protection des écritures DataStore déclenchées par la page. */
    private fun persistDetailSetting(update: suspend () -> Unit) {
        viewModelScope.launch {
            runSuspendCatching { update() }
                .onFailure { _refreshFeedback.trySend(RefreshFeedback.SettingsSaveError) }
        }
    }

    private fun launchVigilanceLoad(city: City, forceRefresh: Boolean) {
        vigilanceJob?.cancel()
        if (!city.isFrenchLocation) {
            _vigilanceState.value = VigilanceUiState.Idle
            return
        }
        vigilanceJob = viewModelScope.launch {
            val previous = (_vigilanceState.value as? VigilanceUiState.Loaded)?.forecast
            if (previous == null) _vigilanceState.value = VigilanceUiState.Loading
            val cachedCoastal = runSuspendCatching {
                marineRepository.getFreshCached(city.id)?.coastal == true
            }
                .getOrDefault(false)
            val result = runSuspendCatching {
                vigilanceRepository.getVigilance(
                    city = city,
                    includeCoast = city.marineEnabled || cachedCoastal,
                    forceRefresh = forceRefresh
                )
            }.getOrElse {
                _vigilanceState.value = previous?.let(VigilanceUiState::Loaded)
                    ?: VigilanceUiState.Idle
                return@launch
            }
            when (result) {
                is ApiResult.Success -> {
                    val vigilance = result.data
                    _vigilanceState.value = if (vigilance != null && vigilance.activeAlerts.isNotEmpty()) {
                        VigilanceUiState.Loaded(vigilance)
                    } else {
                        VigilanceUiState.Idle
                    }
                }
                is ApiResult.Error -> {
                    _vigilanceState.value = previous?.let(VigilanceUiState::Loaded) ?: VigilanceUiState.Idle
                }
            }
        }
    }

    /** Rafraîchissement indépendant du mode Mer / côte. */
    /**
     * Lance le rattrapage manuel de l'historique de fiabilité (même travail que
     * le bouton des Réglages) depuis le bandeau d'avancement. Le résultat arrive
     * par les flows Room déjà observés : bandeau et pastilles se mettent à jour
     * seuls une fois le travail exécuté.
     */
    fun requestBiasHistory() {
        if (biasHistoryRequestPending.value || biasHistoryRefreshState.value.isActive) return
        biasHistoryRequestPending.value = true
        biasHistoryRequestFailed.value = false
        viewModelScope.launch {
            try {
                val feedback = runSuspendCatching {
                    // L'enqueue est asynchrone : son retour immédiat ne prouve
                    // pas que la demande a été enregistrée par WorkManager.
                    BiasRefreshScheduler.triggerManualRefresh(context).await()
                }.fold(
                    onSuccess = { RefreshFeedback.BiasHistoryQueued },
                    onFailure = {
                        biasHistoryRequestFailed.value = true
                        RefreshFeedback.BiasHistoryError
                    }
                )
                _refreshFeedback.trySend(feedback)
            } finally {
                biasHistoryRequestPending.value = false
            }
        }
    }

    fun refreshMarine() {
        viewModelScope.launch {
            val city = findCity() ?: return@launch
            if (city.marineEnabled) launchMarineLoad(city, forceRefresh = true)
        }
    }

    private fun launchMarineLoad(city: City, forceRefresh: Boolean) {
        marineJob?.cancel()
        marineJob = viewModelScope.launch {
            val previous = _marineState.value as? MarineUiState.Loaded
            _marineState.value = previous?.copy(isRefreshing = true) ?: MarineUiState.Loading
            val result = runSuspendCatching {
                marineRepository.getMarine(city, forceRefresh = forceRefresh)
            }.getOrElse { error ->
                val message = error.toUserMessage(context)
                _marineState.value = previous ?: MarineUiState.Error(message)
                if (forceRefresh) {
                    _refreshFeedback.trySend(RefreshFeedback.MarineError(message))
                }
                return@launch
            }
            when (result) {
                is ApiResult.Success -> {
                    _marineState.value = if (result.data.coastal) {
                        MarineUiState.Loaded(result.data)
                    } else {
                        MarineUiState.Error(messageRes = R.string.marine_not_coastal)
                    }
                    if (forceRefresh) {
                        _refreshFeedback.trySend(
                            if (result.data.coastal) RefreshFeedback.MarineRefreshed
                            else RefreshFeedback.MarineNotCoastal
                        )
                    }
                }
                is ApiResult.Error -> {
                    _marineState.value = previous ?: MarineUiState.Error(result.message)
                    if (forceRefresh) {
                        _refreshFeedback.trySend(RefreshFeedback.MarineError(result.message))
                    }
                }
            }
        }
    }

    /**
     * Pull-to-refresh OU bouton refresh : force le réseau.
     *
     * Envoie un [RefreshFeedback] à la fin pour que l'UI affiche un retour
     * visuel global. Sans ce signal, un succès ou un échec sont muets —
     * l'utilisateur doute que son tap ait été reçu.
     */
    fun refresh() {
        if (manualRefreshJob?.isActive == true) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            _isRefreshing.value = true
            try {
                val city = findCity() ?: run {
                    _refreshFeedback.trySend(RefreshFeedback.Error(context.getString(R.string.refresh_city_not_found)))
                    return@launch
                }
                launchVigilanceLoad(city, forceRefresh = true)
                val models = userPreferences.observeEnabledModels().first()
                val expectedGeneration = forecastConfigGeneration
                val result = forecastRepository.refreshCityForecast(
                    city = city,
                    models = models,
                    forecastDays = ForecastDisplayHorizon.DETAIL_REQUEST_DAYS
                )
                // Un refresh réseau réussi est archivé localement par ForecastRepositoryImpl.
                // La comparaison relit ensuite ces snapshots sans aucun appel réseau
                // supplémentaire.
                applyResult(
                    result = result,
                    expectedConfigGeneration = expectedGeneration,
                    expectedModels = models.toSet()
                )
                // Feedback explicite : succès si la requête a abouti, erreur sinon.
                // Le repo retourne déjà Success même avec des erreurs partielles
                // (philosophie tolerant aggregation) — on lit le résultat brut.
                when (result) {
                    is ApiResult.Success -> _refreshFeedback.trySend(RefreshFeedback.Success)
                    is ApiResult.Error -> _refreshFeedback.trySend(RefreshFeedback.Error(result.message))
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                _refreshFeedback.trySend(RefreshFeedback.Error(error.toUserMessage(context)))
            } finally {
                _isRefreshing.value = false
            }
        }
        manualRefreshJob = job
        job.start()
    }

    private fun launchNormalsLoad(city: City) {
        viewModelScope.launch {
            val result = climateNormalsRepository.getNormalsForCity(city)
            if (result is ApiResult.Success) {
                val byKey = result.data.associateBy { it.key }
                resultMutex.withLock {
                    loadedNormals = byKey
                    // Même verrou que les refresh/ticks : une fin de calcul
                    // météo concurrente ne peut plus réécraser ces normales.
                    _state.update { current ->
                        if (current is CityDetailUiState.Loaded) current.copy(normals = byKey)
                        else current
                    }
                }
            }
            // En cas d'erreur, on ignore silencieusement : l'app reste fonctionnelle
            // sans normales (pas de pointillés, pas de coloration). C'est du nice-to-have.
        }
    }

    private suspend fun buildLoadedState(
        forecast: CityForecast,
        engine: ForecastEngine,
        normals: Map<Int, DayNormals>?,
        calculationNow: Instant = clock.instant()
    ): CityDetailUiState.Loaded = withContext(computationDispatcher) {
        val engineContext = engineContextProvider.build(forecast, engine, calculationNow)
        val weekly = confidenceCalculator.weeklyConfidence(forecast, engineContext)
        val hourly = confidenceCalculator.hourlyTemperatureConfidence(forecast, engineContext = engineContext)
        val hourlyPrecip = confidenceCalculator.hourlyPrecipitationConfidence(forecast, engineContext = engineContext)
        val hourlyWind = confidenceCalculator.hourlyWindConfidence(forecast, engineContext = engineContext)
        val hourlyCloud = confidenceCalculator.hourlyCloudConfidence(forecast, engineContext = engineContext)
        val currentConditionDecision = confidenceCalculator.currentWeatherDecision(forecast, calculationNow, engineContext)
        CityDetailUiState.Loaded(
            forecast = forecast,
            weeklyConfidence = weekly,
            hourlyBands = hourly,
            hourlyPrecipBands = hourlyPrecip,
            hourlyWindBands = hourlyWind,
            hourlyCloudBands = hourlyCloud,
            currentTemp = confidenceCalculator.currentTemperature(forecast, calculationNow, engineContext),
            currentCondition = currentConditionDecision.condition,
            currentConditionDecision = currentConditionDecision,
            currentCloudCover = confidenceCalculator.currentCloudCover(forecast, calculationNow, engineContext),
            dailyConditions = confidenceCalculator.dailyConditionsByModel(forecast),
            normals = normals,
            engineContext = engineContext,
            calculatedAt = calculationNow,
            fetchedAt = forecast.fetchedAt
        )
    }

    private suspend fun findCity(): City? =
        cityRepository.observeFavorites().first().firstOrNull { it.id == cityId }

    private suspend fun applyResult(
        result: ApiResult<CityForecast>,
        expectedConfigGeneration: Long? = null,
        expectedModels: Set<WeatherModel>? = null
    ) = resultMutex.withLock {
        if (expectedConfigGeneration != null &&
            expectedConfigGeneration != forecastConfigGeneration
        ) return@withLock

        val previous = _state.value
        val isFirstForConfiguration = expectedConfigGeneration != null &&
            appliedForecastConfigGeneration != expectedConfigGeneration
        val currentModels = (previous as? CityDetailUiState.Loaded)?.forecast?.let {
            it.seriesByModel.keys + it.errors.keys
        }
        val isModelSelectionTransition = isFirstForConfiguration &&
            expectedModels != null &&
            (appliedForecastModels?.let { it != expectedModels }
                ?: (currentModels != null && currentModels != expectedModels))

        // Le chargement initial, un refresh manuel local et le signal partagé
        // peuvent recevoir le même fetch coalescé dans un ordre différent. Ne
        // jamais laisser une valeur identique ou plus ancienne écraser le
        // forecast le plus frais déjà affiché.
        if (result is ApiResult.Success && previous is CityDetailUiState.Loaded) {
            val incomingFetchedAt = result.data.fetchedAt
            val currentFetchedAt = previous.fetchedAt
            val incomingModels = result.data.seriesByModel.keys + result.data.errors.keys
            val isOlder = currentFetchedAt != null &&
                (incomingFetchedAt == null || incomingFetchedAt.isBefore(currentFetchedAt))
            val isSameVersion = currentFetchedAt != null &&
                incomingFetchedAt == currentFetchedAt &&
                incomingModels == currentModels
            if ((isOlder && !isModelSelectionTransition) ||
                (isSameVersion && !isModelSelectionTransition)
            ) {
                if (expectedConfigGeneration != null) {
                    appliedForecastConfigGeneration = expectedConfigGeneration
                    if (expectedModels != null) appliedForecastModels = expectedModels
                }
                return@withLock
            }
        }

        // Une fois un forecast accepté, son City contient le timezone réellement
        // résolu par l'API. Il devient la source de vérité pour les calculs
        // secondaires (biais, dates civiles, repères historiques).
        if (result is ApiResult.Success) {
            cityTimezone.value = result.data.city.timezone
        }

        val next = when (result) {
            is ApiResult.Success -> {
                val engine = userPreferences.observeForecastEngine().first()
                buildLoadedState(result.data, engine, loadedNormals)
            }
            is ApiResult.Error -> {
                if (previous is CityDetailUiState.Loaded) previous
                else CityDetailUiState.Error(result.message)
            }
        }
        // [buildLoadedState] quitte Main. Un flatMapLatest peut avoir annulé
        // la configuration pendant ce calcul ; ne jamais publier sa valeur.
        if (expectedConfigGeneration != null &&
            expectedConfigGeneration != forecastConfigGeneration
        ) return@withLock
        _state.value = next
        if (result is ApiResult.Success && expectedConfigGeneration != null) {
            appliedForecastConfigGeneration = expectedConfigGeneration
            if (expectedModels != null) appliedForecastModels = expectedModels
        }
        if (next is CityDetailUiState.Loaded) {
            launchEvolutionLoad(next.forecast)
        }
    }

    private fun launchEvolutionLoad(forecast: CityForecast) {
        val today = clock.instant().localDateIn(forecast.city.timezone)
        val dates = forecast.seriesByModel.values.asSequence()
            .flatMap { it.daily.dates.asSequence() }
            .filter { !it.isBefore(today) }
            .distinct()
            .sorted()
            .take(EVOLUTION_FORECAST_DAYS)
            .toList()
        if (dates.isEmpty() || forecast.availableModels.isEmpty()) {
            _evolutionState.value = ForecastEvolutionState.Unavailable
            return
        }
        val key = buildString {
            append(forecast.city.id)
            append('|')
            append(forecast.availableModels.joinToString(",") { it.name })
            append('|')
            append(dates.first())
            append('|')
            append(dates.last())
            append('|')
            append(forecast.fetchedAt)
        }
        if (evolutionRequestKey == key &&
            (_evolutionState.value is ForecastEvolutionState.Loaded ||
                _evolutionState.value is ForecastEvolutionState.BuildingHistory)
        ) return

        evolutionRequestKey = key
        evolutionJob?.cancel()
        evolutionJob = viewModelScope.launch {
            _evolutionState.value = ForecastEvolutionState.Loading
            runSuspendCatching {
                when (val result = forecastEvolutionRepository.getPreviousForecasts(
                    city = forecast.city,
                    models = forecast.availableModels,
                    startDate = dates.first(),
                    endDate = dates.last(),
                    referenceAt = forecast.fetchedAt ?: clock.instant()
                )) {
                    is ApiResult.Success -> {
                        val report = withContext(computationDispatcher) {
                            computeForecastEvolution(
                                currentForecast = forecast,
                                previousSamples = result.data.samples,
                                fetchedAt = forecast.fetchedAt
                            )
                        }
                        if (report.hasUsableData) {
                            val highlight = withContext(computationDispatcher) {
                                computeForecastEvolution.buildHighlight(report, today)
                            }
                            _evolutionState.value = ForecastEvolutionState.Loaded(report, highlight)
                        } else {
                            _evolutionState.value = ForecastEvolutionState.BuildingHistory(
                                result.data.oldestSnapshotAt
                            )
                        }
                    }
                    is ApiResult.Error -> {
                        _evolutionState.value = ForecastEvolutionState.Error(result.message)
                    }
                }
            }.onFailure { error ->
                // Un calcul ou un accès local inattendu ne doit jamais laisser
                // la section figée sur son shimmer.
                _evolutionState.value = ForecastEvolutionState.Error(error.toUserMessage(context))
            }
        }
    }

    companion object {
        /**
         * Fenêtre glissante du suivi de biais. Aligné sur le défaut de
         * [ComputeBiasUseCase] et sur la stratégie de retention du worker
         * (35 jours, marge de 5 sur les 30 utilisés ici).
         */
        private const val BIAS_WINDOW_DAYS: Int = 30
        private const val EVOLUTION_FORECAST_DAYS: Int = 7
    }
}

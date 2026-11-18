package com.meteocompare.app.domain.usecase

import com.meteocompare.app.core.util.apiTimezoneOrAuto
import com.meteocompare.app.core.util.localDateIn
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.core.util.validZoneOrNull
import com.meteocompare.app.data.remote.ClimateArchiveApi
import com.meteocompare.app.data.repository.HistoricalWeatherRepository
import com.meteocompare.app.data.repository.StationTmaxSource
import com.meteocompare.app.domain.model.HistoricalRequestGate
import com.meteocompare.app.domain.model.StorageWriteGate
import com.meteocompare.app.domain.model.storageWrites
import dagger.Lazy
import com.meteocompare.app.di.IoDispatcher
import com.meteocompare.app.domain.model.BiasVariable
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.MetarStation
import com.meteocompare.app.domain.repository.BiasSampleRepository
import com.meteocompare.app.domain.repository.ObservationBiasRecord
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Récupère les données historiques de référence manquantes pour une ville et les
 * enregistre dans le repo de biais. La référence Open-Meteo est une réanalyse
 * (observations assimilées + modélisation), pas une mesure de station au point exact.
 *
 * ## Station reference
 *
 * With a calibration station, Tmax comes from its METAR reports: against
 * stations the reanalysis is about 0.5 °C too cold for Tmax, and correcting
 * towards it made D+1 Tmax worse (see `scripts/backtest/results`). A day
 * without enough reports stays without Tmax: it is never filled from the
 * reanalysis, so two references are never mixed in the same window.
 *
 * Rain and max wind stay on the reanalysis, read at the station's
 * coordinates: METAR outside the US do not report rain, and an airport
 * anemometer, more exposed, would inflate the wind shown in town.
 *
 * ## Stratégie delta
 *
 * L'endpoint archive Open-Meteo transfère une série quotidienne complète.
 * On minimise le trafic :
 *   1. Lecture de [BiasSampleRepository.earliestMissingReferenceDate]. La
 *      requête Room repère le premier forecast passé sans référence, y compris
 *      un trou interne au milieu d'une série.
 *   2. Tant qu’aucune prévision Previous Runs J+1 n’est vérifiable, aucun
 *      appel archive n’est effectué.
 *   3. La fenêtre est bornée à 30 jours maximum et se termine hier.
 *   4. Un seul appel HTTP couvre les 3 variables (l'API archive prend
 *      `daily=temperature_2m_max,precipitation_sum,wind_speed_10m_max` en une
 *      passe).
 *
 * ## Bootstrap
 *
 * Première utilisation sans bootstrap : aucune prévision passée n'existe
 * encore, donc le use case retourne immédiatement sans réseau. Le bouton des
 * réglages peut d'abord insérer des prévisions J+1 archivées via
 * [BootstrapBiasHistoryUseCase], puis ce use case récupère leurs références.
 * Le bootstrap manuel et l'entretien quotidien utilisent tous deux Previous Runs.
 *
 * ## Robustesse
 *
 * La référence historique peut ne pas exposer immédiatement les jours les plus
 * récents. On enregistre
 * uniquement les jours effectivement retournés par l'API — le tableau `time`
 * de la réponse fait foi, pas le tableau `[start, end]` qu'on a demandé.
 *
 * Valeurs `null` dans les listes (jour sans référence exploitable) skippées.
 *
 * ## Erreurs
 *
 * Les erreurs réseau/HTTP sont propagées en exception à l'appelant (le
 * [com.meteocompare.app.data.worker.BiasRefreshWorker] les traite comme un
 * `Result.retry()`). Ce use case ne s'en occupe pas : sa responsabilité est
 * "fetch + persist", pas la politique de retry.
 */
@Singleton
class FetchBiasObservationsUseCase @Inject constructor(
    private val archiveApi: ClimateArchiveApi,
    private val stationTmaxSource: StationTmaxSource,
    private val biasRepository: BiasSampleRepository,
    @param:IoDispatcher private val io: CoroutineDispatcher,
    private val history: Lazy<HistoricalWeatherRepository>,
    private val clock: Clock = Clock.systemUTC()
) {

    /**
     * @param city ville pour laquelle fetcher.
     * @param today utile pour tests : la date de référence "aujourd'hui".
     * @param station calibration station; [city] must then carry its coordinates
     *   (see [com.meteocompare.app.domain.model.CalibrationPoint.site]).
     * @return nombre de jours effectivement enregistrés (0 si rien à fetcher).
     */
    suspend operator fun invoke(
        city: City,
        today: LocalDate = clock.instant().localDateIn(city.timezone),
        station: MetarStation? = null
    ): Int = withContext(io) {
        val storageTicket = storageWrites.ticket(city.id)
        HistoricalRequestGate.archive(city.id) { fetchLocked(city, today, storageTicket, station) }
    }

    private suspend fun fetchLocked(city: City, today: LocalDate, storageTicket: StorageWriteGate.Ticket,
                                    station: MetarStation?): Int {
        val end = today.minusDays(1)
        var earliestMissing = biasRepository.earliestMissingReferenceDate(
            cityId = city.id,
            upToDate = end
        ) ?: return 0

        // Reuse the full historical archive already downloaded by the popup. This
        // is the calibration writer, not a browsing side effect. Do not copy rows
        // that are already valid in Room or touch provisional model estimates.
        // That archive is the reanalysis at the city itself: never copied into a
        // station-based history.
        val local = if (station != null) emptyList() else history.get().cachedCalibrationReferences(city,
            maxOf(earliestMissing, end.minusDays((MAX_BOOTSTRAP_DAYS - 1).toLong())), end)
        val covered = local.map { it.targetDate }.toMutableSet()
        if (local.isNotEmpty()) {
            if (!storageWrites.persist(storageTicket) { biasRepository.recordObservations(local) }) return 0
            earliestMissing = biasRepository.earliestMissingReferenceDate(city.id, end) ?: return covered.size
        }
        // Jamais plus de 30 jours en une passe, même après une longue absence.
        val cappedStart = maxOf(
            earliestMissing,
            end.minusDays((MAX_BOOTSTRAP_DAYS - 1).toLong())
        )

        if (cappedStart > end) return covered.size

        val response = archiveApi.archive(
            latitude = city.latitude,
            longitude = city.longitude,
            startDate = cappedStart.format(ISO_DATE),
            endDate = end.format(ISO_DATE),
            daily = ClimateArchiveApi.BIAS_DAILY_VARS,
            timezone = apiTimezoneOrAuto(city.timezone)
        )

        val timeStrs = response.daily.time
        val tempMax = response.daily.tempMax
        val precipSum = response.daily.precipSum
        val windMax = response.daily.windSpeedMax
        // Archive unreachable: the days stay without Tmax and are requested again at the next cycle.
        val stationTmax = station?.let {
            val zone = validZoneOrNull(city.timezone) ?: resolveZoneOrUtc(response.timezone)
            stationTmaxSource.dailyTmax(it.icao, cappedStart, end, zone).orEmpty()
        }

        // Chaque série est lue indépendamment. Toutes les lignes sont ensuite
        // persistées en une transaction Room pour éviter 30 × 3 transactions.
        val fetchedAt = clock.instant()
        val records = ArrayList<ObservationBiasRecord>(timeStrs.size * 3)
        for (i in timeStrs.indices) {
            val date = runCatching { LocalDate.parse(timeStrs[i], ISO_DATE) }.getOrNull()
                ?: continue
            // Défense contre une réponse serveur contenant un jour hors de la
            // fenêtre demandée : ne jamais polluer la série locale.
            if (date < cappedStart || date > end) continue
            var recordedForDate = false

            ForecastPhysicalLimits.temperature(
                if (stationTmax != null) stationTmax[date] else tempMax.getOrNull(i)
            )?.let { value ->
                records += ObservationBiasRecord(
                    city.id, BiasVariable.TEMPERATURE, date, value, fetchedAt
                )
                recordedForDate = true
            }
            ForecastPhysicalLimits.precipitation(precipSum?.getOrNull(i))?.let { value ->
                records += ObservationBiasRecord(
                    city.id, BiasVariable.PRECIPITATION, date, value, fetchedAt
                )
                recordedForDate = true
            }
            ForecastPhysicalLimits.wind(windMax?.getOrNull(i))?.let { value ->
                records += ObservationBiasRecord(
                    city.id, BiasVariable.WIND_SPEED, date, value, fetchedAt
                )
                recordedForDate = true
            }
            if (recordedForDate) covered.add(date)
        }
        if (!storageWrites.persist(storageTicket) { biasRepository.recordObservations(records) }) return 0
        return covered.size
    }

    companion object {
        /**
         * Nombre max de jours à fetcher en une passe. Aligné sur la fenêtre du
         * biais (30) : au premier lancement, on remplit exactement ce qu'il
         * faut pour un calcul complet lorsque 14 prévisions J+1 ont été
         * disponibles, par bootstrap manuel ou entretien quotidien Previous Runs.
         */
        private const val MAX_BOOTSTRAP_DAYS = 30

        private val ISO_DATE: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    }
}

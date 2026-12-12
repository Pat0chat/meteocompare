package com.meteocompare.app.data.repository

import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.data.local.ForecastEvolutionDao
import com.meteocompare.app.data.local.ForecastEvolutionEntity
import com.meteocompare.app.data.storage.StorageRetention
import com.meteocompare.app.di.IoDispatcher
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.StorageWriteGate
import com.meteocompare.app.domain.model.storageWrites
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.ForecastEvolutionVariable
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.util.hasCompleteCivilDayHourlyCoverage
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Enregistre localement les prévisions fraîchement récupérées par le Forecast API.
 *
 * Aucun appel réseau n'est déclenché ici. Le recorder est appelé uniquement
 * après un fetch météo réussi et transforme le forecast déjà en mémoire en
 * trois métriques quotidiennes : Tmax, cumul de précipitations et vent max.
 */
@Singleton
class ForecastEvolutionRecorder @Inject constructor(
    private val dao: ForecastEvolutionDao,
    @param:IoDispatcher private val io: CoroutineDispatcher
) {
    suspend fun record(forecast: CityForecast) = record(forecast, storageWrites.ticket(forecast.city.id))

    internal suspend fun record(forecast: CityForecast, storageTicket: StorageWriteGate.Ticket) = withContext(io) {
        // Never build a history of where the user has travelled.
        if (CurrentLocationStore.isCurrentCity(forecast.city.id)) return@withContext
        val capturedAt = forecast.fetchedAt ?: return@withContext
        val capturedMs = capturedAt.toEpochMilli()
        val bucket = capturedMs / SNAPSHOT_BUCKET_MS
        // Avoid all hourly coverage scans when a snapshot already exists. The transaction
        // below remains the final race-safe guard.
        if (dao.snapshotBucketExists(forecast.city.id, bucket)) return@withContext
        val zone = resolveZoneOrUtc(forecast.city.timezone)
        val entities = buildList {
            forecast.seriesByModel.forEach { (model, series) ->
                series.daily.dates.forEachIndexed { index, date ->
                    // Une valeur daily située à la limite d'horizon peut être
                    // calculée sur une journée partielle. Pour l'évolution,
                    // cela créerait de faux changements (surtout sur le cumul
                    // pluie). On n'historise donc chaque métrique que si sa
                    // série horaire couvre entièrement la journée civile.
                    if (series.hasCompleteCivilDayHourlyCoverage(date, ForecastEvolutionVariable.TEMPERATURE, zone)) {
                        ForecastPhysicalLimits.dailyTemperaturePair(
                            series.daily.tempMax.getOrNull(index),
                            series.daily.tempMin.getOrNull(index)
                        ).first
                            ?.let { value ->
                                add(
                                    entity(
                                        cityId = forecast.city.id,
                                        model = model,
                                        variable = ForecastEvolutionVariable.TEMPERATURE,
                                        targetDateEpochDay = date.toEpochDay(),
                                        snapshotBucket = bucket,
                                        snapshotAtEpochMs = capturedMs,
                                        value = value
                                    )
                                )
                            }
                    }
                    if (series.hasCompleteCivilDayHourlyCoverage(date, ForecastEvolutionVariable.PRECIPITATION, zone)) {
                        ForecastPhysicalLimits.precipitation(
                            series.daily.precipitationSum.getOrNull(index)
                        )
                            ?.let { value ->
                                add(
                                    entity(
                                        cityId = forecast.city.id,
                                        model = model,
                                        variable = ForecastEvolutionVariable.PRECIPITATION,
                                        targetDateEpochDay = date.toEpochDay(),
                                        snapshotBucket = bucket,
                                        snapshotAtEpochMs = capturedMs,
                                        value = value
                                    )
                                )
                            }
                    }
                    if (series.hasCompleteCivilDayHourlyCoverage(date, ForecastEvolutionVariable.WIND, zone)) {
                        ForecastPhysicalLimits.wind(
                            series.daily.windSpeedMax.getOrNull(index)
                        )
                            ?.let { value ->
                                add(
                                    entity(
                                        cityId = forecast.city.id,
                                        model = model,
                                        variable = ForecastEvolutionVariable.WIND,
                                        targetDateEpochDay = date.toEpochDay(),
                                        snapshotBucket = bucket,
                                        snapshotAtEpochMs = capturedMs,
                                        value = value
                                    )
                                )
                            }
                    }
                }
            }
        }
        storageWrites.persist(storageTicket) {
            val inserted = dao.insertSnapshotBucketIfAbsent(
                cityId = forecast.city.id,
                snapshotBucket = bucket,
                samples = entities
            )
            if (inserted) dao.purgeCapturedBefore(capturedMs - RETENTION_MS)
        }
        Unit
    }

    suspend fun clearCity(cityId: String) = withContext(io) {
        dao.deleteForCity(cityId)
    }

    private fun entity(
        cityId: String,
        model: WeatherModel,
        variable: ForecastEvolutionVariable,
        targetDateEpochDay: Long,
        snapshotBucket: Long,
        snapshotAtEpochMs: Long,
        value: Double
    ) = ForecastEvolutionEntity(
        cityId = cityId,
        modelKey = model.name,
        variable = variable.name,
        targetDateEpochDay = targetDateEpochDay,
        snapshotBucket = snapshotBucket,
        snapshotAtEpochMs = snapshotAtEpochMs,
        value = value,
        sourceApiKey = model.apiKey,
        resolutionKm = model.resolutionKm
    )

    companion object {
        /** Au plus un snapshot utile par tranche de 3 h et par valeur métier. */
        internal const val SNAPSHOT_BUCKET_MS = 3L * 60L * 60L * 1000L
        private const val RETENTION_MS = StorageRetention.EVOLUTION_DAYS * StorageRetention.DAY_MS
    }
}

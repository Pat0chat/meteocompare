package com.meteocompare.app.data.repository

import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.data.local.ForecastEvolutionDao
import com.meteocompare.app.data.local.ForecastEvolutionEntity
import com.meteocompare.app.data.storage.StorageRetention
import com.meteocompare.app.di.IoDispatcher
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.usecase.EngineComparisonDay
import com.meteocompare.app.domain.util.hasCompleteCivilDayHourlyCoverage
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Persist the actual four-engine comparison already computed by the application.
 * Never run the engines retrospectively with present-day calibration. */
@Singleton
class HistoricalEngineRecorder @Inject constructor(private val dao: ForecastEvolutionDao,
    @param:IoDispatcher private val io: CoroutineDispatcher) {
    internal suspend fun record(forecast: CityForecast, days: List<EngineComparisonDay>, calculatedAt: Instant, contextSignature: String,
                                storageTicket: StorageWriteGate.Ticket) = withContext(io) {
        if (HistoricalWeatherRepository.historyLocationExcluded(forecast.city.id) || forecast.fetchedAt == null || forecast.fetchedAt > calculatedAt) return@withContext
        val zone = resolveZoneOrUtc(forecast.city.timezone)
        val today = calculatedAt.atZone(zone).toLocalDate()
        val bucket = calculatedAt.toEpochMilli() / ForecastEvolutionRecorder.SNAPSHOT_BUCKET_MS
        if (dao.engineBucketExists(forecast.city.id, bucket)) return@withContext
        val contextHash = java.security.MessageDigest.getInstance("SHA-256").digest(contextSignature.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        val source = "meteocompare:${com.meteocompare.app.BuildConfig.VERSION_NAME}:${forecast.fetchedAt}:$contextHash"
        val rows = buildList {
            for (day in days) {
                if (day.date <= today || day.date > today.plusDays(7) || day.byEngine.size != 4) continue
                for (variable in ForecastEvolutionVariable.entries) {
                    // A consolidated total from a partially covered civil day cannot be verified fairly.
                    val participating = forecast.seriesByModel.values.filter { series ->
                        val index = series.daily.dates.indexOf(day.date)
                        when (variable) {
                            ForecastEvolutionVariable.TEMPERATURE -> ForecastPhysicalLimits.temperature(series.daily.tempMax.getOrNull(index))
                            ForecastEvolutionVariable.PRECIPITATION -> ForecastPhysicalLimits.precipitation(series.daily.precipitationSum.getOrNull(index))
                            ForecastEvolutionVariable.WIND -> ForecastPhysicalLimits.wind(series.daily.windSpeedMax.getOrNull(index))
                        } != null
                    }
                    if (participating.isEmpty() || participating.any { !it.hasCompleteCivilDayHourlyCoverage(day.date, variable, zone) }) continue
                    for ((engine, value) in day.byEngine) {
                        val number = when (variable) {
                            ForecastEvolutionVariable.TEMPERATURE -> ForecastPhysicalLimits.temperature(value.tempMax)
                            ForecastEvolutionVariable.PRECIPITATION -> ForecastPhysicalLimits.precipitation(value.precipitationAmountMm)
                            ForecastEvolutionVariable.WIND -> ForecastPhysicalLimits.wind(value.windKmh)
                        } ?: continue
                        add(ForecastEvolutionEntity(forecast.city.id, "ENGINE:${engine.name}", variable.name,
                            day.date.toEpochDay(), bucket, calculatedAt.toEpochMilli(), number,
                            sourceApiKey = source))
                    }
                }
            }
        }
        storageWrites.persist(storageTicket) {
            dao.insertEngineBucketIfAbsent(forecast.city.id, bucket, rows)
            dao.purgeCapturedBefore(StorageRetention.cutoff(calculatedAt.toEpochMilli(), StorageRetention.EVOLUTION_DAYS))
        }
        Unit
    }
}

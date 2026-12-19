package com.meteocompare.app.data.repository

import android.content.Context
import com.meteocompare.app.R
import com.meteocompare.app.core.network.ApiResult
import com.meteocompare.app.core.network.NetworkDiagnostics
import com.meteocompare.app.core.network.NetworkService
import com.meteocompare.app.core.network.NetworkMonitor
import com.meteocompare.app.core.network.apiCall
import com.meteocompare.app.core.network.toUserMessage
import com.meteocompare.app.core.util.localDateIn
import com.meteocompare.app.core.util.runSuspendCatching
import com.meteocompare.app.data.local.ClimateNormalDao
import com.meteocompare.app.data.local.ClimateNormalEntity
import com.meteocompare.app.data.remote.ClimateArchiveApi
import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.di.DefaultDispatcher
import com.meteocompare.app.di.IoDispatcher
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.storageWrites
import com.meteocompare.app.domain.model.DayNormals
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.repository.ClimateNormalsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Clock
import java.time.LocalDate
import java.time.MonthDay
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Stratégie identique à la version antérieure :
 *
 *   1. Cache local Room. Si fresh (< 180 jours), retourne directement.
 *   2. Sinon, fetch 10 années de réanalyse ERA5 Open-Meteo (~3650 lignes daily).
 *   3. Agrégation locale : pour chaque (month, day), moyenne sur les années
 *      où la donnée existe.
 *   4. Persiste dans Room et retourne.
 *
 * Les repères affichés sur la bande horaire sont uniquement thermiques :
 * Tmax/Tmin journaliers ERA5. Les anciennes moyennes de cumul pluie journalier
 * et de vent max journalier ne sont plus utilisées comme overlays horaires,
 * car elles n'ont pas la même fenêtre temporelle que les séries du graphe.
 * Les colonnes Room historiques restent nullables pour compatibilité de schéma.
 */
@Singleton
class ClimateNormalsRepositoryImpl @Inject constructor(
    private val api: ClimateArchiveApi,
    private val dao: ClimateNormalDao,
    private val networkMonitor: NetworkMonitor,
    @param:ApplicationContext private val context: Context,
    private val clock: Clock,
    @param:IoDispatcher private val io: CoroutineDispatcher,
    @param:DefaultDispatcher private val computation: CoroutineDispatcher = Dispatchers.Default
) : ClimateNormalsRepository {

    companion object {
        private const val YEARS_OF_HISTORY = ClimateArchiveAggregation.YEARS_OF_HISTORY
        private const val CACHE_FRESHNESS_MS = 180L * 24L * 60L * 60L * 1000L // 180 jours
        /** Série homogène pour une référence climatique : évite le Best Match multi-datasets. */
        internal const val NORMALS_REANALYSIS_MODEL = "era5"
        /**
         * Namespace logique du cache climatique. Il donne une provenance aux
         * lignes sans modifier le schéma Room : les anciens caches « Best Match »
         * restent sous `cityId`, les nouveaux sous `era5-v1:<cityId>`.
         */
        internal const val CLIMATE_CACHE_NAMESPACE = "era5-v1"

        internal fun cacheCityId(cityId: String): String =
            "$CLIMATE_CACHE_NAMESPACE:$cityId"

        internal fun aggregate(response: ArchiveResponseDto): List<DayNormals> =
            ClimateArchiveAggregation.aggregate(response)

        internal fun isArchivePayloadComplete(
            response: ArchiveResponseDto, startDate: LocalDate, endDate: LocalDate
        ): Boolean = ClimateArchiveAggregation.completeNormals(response, startDate, endDate) != null
    }

    override suspend fun getNormalsForCity(city: City): ApiResult<List<DayNormals>> = try {
        getNormalsForCityInternal(city)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        // Le contrat repository reste total même si Room, le mapping ou
        // l'agrégation échoue de manière inattendue.
        ApiResult.Error(error, error.toUserMessage(context))
    }

    private suspend fun getNormalsForCityInternal(city: City): ApiResult<List<DayNormals>> =
        withContext(io) {
            val storageTicket = storageWrites.ticket(city.id)
            // 1. Vérifie d'abord le cache ERA5 versionné. Les lignes des
            // versions précédentes utilisaient directement `city.id` et sont
            // volontairement exclues du calcul de fraîcheur : leur source
            // « Best Match » n'est pas homogène sur 10 ans.
            val cacheId = cacheCityId(city.id)
            val movingZone = CurrentLocationStore.isCurrentCity(city.id)
            val rawCached = if (movingZone) emptyList() else dao.getForCity(cacheId)
            val cached = rawCached.filter { it.hasValidThermalReference() }
            // Valid partial caches remain usable; invalid rows trigger a refresh when online.
            if (cached.isNotEmpty() && cached.size == rawCached.size) {
                val oldest = dao.getOldestComputedAt(cacheId) ?: 0L
                // Un recul d'horloge ne doit pas transformer un cache ERA5
                // valide en refetch de dix années à chaque ouverture.
                val ageMs = (clock.millis() - oldest).coerceAtLeast(0L)
                val isFresh = ageMs < CACHE_FRESHNESS_MS
                if (isFresh) {
                    return@withContext ApiResult.Success(cached.map { it.toDomain() })
                }
            }

            // Ancien cache sans provenance : il ne peut jamais être considéré
            // « frais » par cette version, mais reste un fallback de disponibilité
            // si le réseau est absent ou si la réanalyse ne répond pas.
            val legacyCached = if (!movingZone && cached.isEmpty()) dao.getForCity(city.id) else emptyList()
            val validLegacy = legacyCached.filter { it.hasValidThermalReference() }
            val fallbackCache = cached.ifEmpty { validLegacy }

            // 2. Cache absent ou stale → fetch + agrégation
            if (!networkMonitor.isOnline()) {
                return@withContext if (fallbackCache.isNotEmpty()) {
                    ApiResult.Success(fallbackCache.map { it.toDomain() })
                } else {
                    NetworkDiagnostics.store.recordOffline(NetworkService.ARCHIVE)
                    ApiResult.Error(
                        IOException("No network"),
                        context.getString(R.string.error_no_network)
                    )
                }
            }

            val today = clock.instant().localDateIn(city.timezone)
            val endDate = today.withDayOfYear(1).minusDays(1) // 31 déc N-1
            val startDate = endDate.minusYears(YEARS_OF_HISTORY.toLong() - 1)
                .withDayOfYear(1)                              // 1 jan N-10

            val result = apiCall(context) {
                api.archive(
                    latitude = city.latitude,
                    longitude = city.longitude,
                    startDate = startDate.toString(),
                    endDate = endDate.toString(),
                    daily = ClimateArchiveApi.NORMALS_DAILY_VARS,
                    models = NORMALS_REANALYSIS_MODEL
                )
            }.onError { error, _ ->
                NetworkDiagnostics.store.recordApplicationFailure(NetworkService.ARCHIVE, error)
            }

            when (result) {
                is ApiResult.Error -> {
                    if (fallbackCache.isNotEmpty()) {
                        ApiResult.Success(fallbackCache.map { it.toDomain() })
                    } else {
                        result
                    }
                }
                is ApiResult.Success -> {
                    // Un HTTP 200 ne suffit pas : une réponse vide/partielle ne
                    // doit jamais remplacer un cache ERA5 10 ans déjà valide.
                    val normals = withContext(computation) {
                        ClimateArchiveAggregation.completeNormals(result.data, startDate, endDate)
                    }
                    if (normals == null) {
                        return@withContext if (fallbackCache.isNotEmpty()) {
                            ApiResult.Success(fallbackCache.map { it.toDomain() })
                        } else {
                            ApiResult.Error(
                                IllegalStateException("Incomplete ERA5 archive payload"),
                                context.getString(R.string.error_unknown)
                            )
                        }
                    }

                    val now = clock.millis()
                    val entities = normals.map { it.toEntity(cacheId, now) }
                    if (!movingZone) runSuspendCatching {
                        storageWrites.persist(storageTicket) {
                            dao.replaceForCity(cacheId, entities)
                            // Une fois la source ERA5 matérialisée, l'ancien cache sans
                            // provenance n'a plus de rôle de fallback et peut être purgé.
                            if (legacyCached.isNotEmpty()) dao.deleteForCity(city.id)
                        }
                    }.onFailure { error ->
                        // La donnée calculée reste affichable même si Room est
                        // momentanément indisponible ; la persistance sera
                        // retentée à une prochaine consultation.
                        android.util.Log.w(
                            "MeteoCompare/Climate",
                            "Climate normals cache write failed for city=${city.id}",
                            error
                        )
                    }
                    ApiResult.Success(normals)
                }
            }
        }

    private fun ClimateNormalEntity.hasValidThermalReference(): Boolean =
        runCatching { MonthDay.of(month, day) }.isSuccess &&
            ForecastPhysicalLimits.temperature(tempMaxNormal) != null &&
            ForecastPhysicalLimits.temperature(tempMinNormal) != null && tempMaxNormal >= tempMinNormal

    private fun ClimateNormalEntity.toDomain() = DayNormals(
        month = month, day = day,
        tempMaxNormal = tempMaxNormal,
        tempMinNormal = tempMinNormal,
        precipMeanNormal = precipMeanNormal,
        windMeanNormal = windMeanNormal
    )

    private fun DayNormals.toEntity(cityId: String, now: Long) = ClimateNormalEntity(
        cityId = cityId,
        month = month, day = day,
        tempMaxNormal = tempMaxNormal,
        tempMinNormal = tempMinNormal,
        precipMeanNormal = precipMeanNormal,
        windMeanNormal = windMeanNormal,
        computedAt = now
    )
}

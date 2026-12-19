package com.meteocompare.app.data.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.meteocompare.app.R
import com.meteocompare.app.core.locale.applyPersistedLocale
import com.meteocompare.app.core.network.ApiResult
import com.meteocompare.app.core.network.NetworkDiagnostics
import com.meteocompare.app.core.network.NetworkService
import com.meteocompare.app.core.network.NetworkMonitor
import com.meteocompare.app.core.network.apiCall
import com.meteocompare.app.core.network.toUserMessage
import com.meteocompare.app.core.util.runSuspendCatching
import com.meteocompare.app.data.mapper.toDomain
import com.meteocompare.app.data.remote.MarineApi
import com.meteocompare.app.di.IoDispatcher
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.storageWrites
import com.meteocompare.app.data.storage.StorageRetention
import com.meteocompare.app.data.storage.pruneCache
import com.meteocompare.app.domain.model.MarineForecast
import com.meteocompare.app.domain.repository.MarineRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Clock
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal val Context.marineDataStore by preferencesDataStore(name = "marine_cache")

@Singleton
class MarineRepositoryImpl @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: MarineApi,
    private val json: Json,
    private val networkMonitor: NetworkMonitor,
    private val clock: Clock,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : MarineRepository {

    /** Évite les doublons Home/Détails pour une même ville. */
    private val requestLocks = Array(32) { Mutex() }

    override suspend fun getMarine(city: City, forceRefresh: Boolean): ApiResult<MarineForecast> = try {
        getMarineInternal(city, forceRefresh)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        ApiResult.Error(error, error.toUserMessage(applyPersistedLocale(context)))
    }

    private suspend fun getMarineInternal(
        city: City,
        forceRefresh: Boolean
    ): ApiResult<MarineForecast> = withContext(ioDispatcher) {
        val storageTicket = storageWrites.ticket(city.id)
        requestLocks[(city.id.hashCode() and Int.MAX_VALUE) % requestLocks.size].withLock {
            // Relire sous le verrou : un autre caller a pu remplir le cache
            // pendant notre attente.
            val cached = readCached(city.id)
            if (!forceRefresh && cached != null &&
                MarineCachePolicy.isFresh(cached.fetchedAtEpochMs, clock.millis())
            ) {
                return@withLock ApiResult.Success(cached)
            }
            val localizedContext = applyPersistedLocale(context)
            if (!networkMonitor.isOnline()) {
                // La page détail peut relire un cache même expiré hors ligne,
                // mais une activation / actualisation forcée exige une validation réseau fraîche.
                if (!forceRefresh && cached != null) return@withLock ApiResult.Success(cached)
                NetworkDiagnostics.store.recordOffline(NetworkService.MARINE)
                return@withLock ApiResult.Error(
                    IOException("No network"),
                    localizedContext.getString(R.string.error_no_network)
                )
            }
            val result = apiCall(localizedContext) {
                api.getMarine(
                    latitude = city.latitude,
                    longitude = city.longitude,
                    timezone = city.timezone?.takeIf { tz ->
                        runCatching { ZoneId.of(tz) }.isSuccess
                    } ?: "auto"
                ).toDomain(city, fetchedAtEpochMs = clock.millis())
            }.onError { error, _ ->
                NetworkDiagnostics.store.recordApplicationFailure(NetworkService.MARINE, error)
            }
            // La disponibilité côtière est elle aussi mise en cache : la Home
            // peut afficher sa pastille sans revalider une ville intérieure à
            // chaque ouverture. Une activation explicite utilise forceRefresh
            // et contourne donc toujours cette décision mise en cache.
            if (result is ApiResult.Success) {
                // Le réseau a réussi : une panne DataStore ne doit pas changer
                // ce succès en erreur utilisateur. Le prochain appel pourra
                // retenter la persistance.
                runSuspendCatching { storageWrites.persist(storageTicket) { save(city.id, result.data) } }
                    .onFailure { error ->
                        android.util.Log.w(
                            "MeteoCompare/Marine",
                            "Marine cache write failed for city=${city.id}",
                            error
                        )
                    }
            }
            result
        }
    }

    override suspend fun getCached(cityId: String): MarineForecast? = withContext(ioDispatcher) {
        readCached(cityId)
    }

    override suspend fun getFreshCached(cityId: String): MarineForecast? = withContext(ioDispatcher) {
        readCached(cityId)?.takeIf {
            MarineCachePolicy.isFresh(it.fetchedAtEpochMs, clock.millis())
        }
    }

    override suspend fun clear(cityId: String) = withContext(ioDispatcher) {
        storageWrites.exclusive {
            if (isUnused(cityId)) context.marineDataStore.edit { it.remove(key(cityId)) }
        }
        Unit
    }

    private suspend fun readCached(cityId: String): MarineForecast? {
        val raw = context.marineDataStore.data.first()[key(cityId)] ?: return null
        return runCatching { json.decodeFromString(MarineForecast.serializer(), raw) }.getOrNull()
    }

    private suspend fun save(cityId: String, data: MarineForecast) {
        context.marineDataStore.edit { prefs ->
            prefs[key(cityId)] = json.encodeToString(MarineForecast.serializer(), data)
            prefs.pruneCache("marine_", json, "fetchedAtEpochMs", clock.millis(), StorageRetention.MARINE_DAYS,
                StorageRetention.LOCATION_CACHE_COUNT, maintenance = false)
        }
    }

    private fun key(cityId: String) = stringPreferencesKey("marine_$cityId")
}

internal object MarineCachePolicy {
    fun isFresh(fetchedAtEpochMs: Long, nowEpochMs: Long): Boolean {
        // Une correction NTP ou manuelle peut faire reculer l'horloge. Un
        // timestamp alors légèrement futur doit être traité comme âgé de zéro,
        // sinon chaque affichage relancerait inutilement le réseau.
        val ageMs = (nowEpochMs - fetchedAtEpochMs).coerceAtLeast(0L)
        return ageMs < MarineRepository.AVAILABILITY_CACHE_TTL_MS
    }
}

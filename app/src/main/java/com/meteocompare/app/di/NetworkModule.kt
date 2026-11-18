package com.meteocompare.app.di

import android.content.Context
import android.util.Log
import com.meteocompare.app.BuildConfig
import com.meteocompare.app.core.network.CanonicalMetricUnitsInterceptor
import com.meteocompare.app.core.network.NetworkDiagnosticListener
import com.meteocompare.app.core.network.NetworkService
import com.meteocompare.app.core.network.MeteoCompareClientHeaderInterceptor
import com.meteocompare.app.core.network.OpenMeteoClockDebugInterceptor
import com.meteocompare.app.core.network.OsmCacheDiagnosticsInterceptor
import com.meteocompare.app.data.remote.ClimateArchiveApi
import com.meteocompare.app.data.remote.ElevationApi
import com.meteocompare.app.data.remote.GeocodingApi
import com.meteocompare.app.data.remote.MarineApi
import com.meteocompare.app.data.remote.MetarArchiveApi
import com.meteocompare.app.data.remote.MeteoCompareApi
import com.meteocompare.app.data.remote.OpenMeteoApi
import com.meteocompare.app.data.remote.PreviousRunsApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ForecastRetrofit

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class GeocodingRetrofit

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MarineRetrofit

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ArchiveRetrofit

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PreviousRunsRetrofit

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MeteoCompareRetrofit

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MetarArchiveRetrofit

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MeteoCompareOkHttp

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class RadarOkHttp

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    @Provides
    @Singleton
    fun provideOkHttp(): OkHttpClient {
        // Bornes explicites : évite qu'un refresh de nombreuses villes ou un
        // enchaînement app + widgets ne crée des dizaines d'appels actifs. Les
        // appels supplémentaires restent dans la queue OkHttp sans occuper de
        // socket ni lancer du parsing concurrent.
        val dispatcher = Dispatcher().apply {
            maxRequests = 8
            maxRequestsPerHost = 4
        }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .eventListenerFactory(NetworkDiagnosticListener.factory())
            .addInterceptor(CanonicalMetricUnitsInterceptor())
            .apply {
                if (BuildConfig.DEBUG) {
                    addInterceptor(OpenMeteoClockDebugInterceptor())
                    addInterceptor(HttpLoggingInterceptor { message ->
                        val safe = message
                            .replace(Regex("([?&](?:latitude|longitude)=)[^&\\s]+"), "$1[redacted]")
                            .replace(Regex("(/512/\\d+/)-?\\d+(?:\\.\\d+)?/-?\\d+(?:\\.\\d+)?(?=/)"), "$1[redacted]/[redacted]")
                        Log.d("MeteoCompare/Http", safe)
                    }.apply { level = HttpLoggingInterceptor.Level.BASIC })
                }
            }
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            // Borne totale incluant DNS, redirects, retries et lecture. Aucun
            // appel ne peut survivre indéfiniment après disparition de l'écran.
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Client réservé au Worker MeteoCompare. Le client de base reste partagé
     * avec Open-Meteo, sans lui transmettre l'identité propre à l'application.
     */
    @Provides
    @Singleton
    @MeteoCompareOkHttp
    fun provideMeteoCompareOkHttp(client: OkHttpClient): OkHttpClient =
        client.newBuilder()
            .eventListenerFactory(NetworkDiagnosticListener.factory(serviceFor = { NetworkService.METEOCOMPARE }))
            .addInterceptor(MeteoCompareClientHeaderInterceptor())
            .build()

    /**
     * Client réservé aux ressources radar/cartographiques.
     *
     * Le cache disque persistant est indispensable pour les tuiles
     * tile.openstreetmap.org : OkHttp respecte nativement Cache-Control, Expires,
     * ETag et Last-Modified et émet des requêtes conditionnelles lorsque nécessaire.
     * Le cache reste dans cacheDir : il n'est pas sauvegardé par Android et peut
     * être purgé automatiquement par le système en cas de pression disque.
     * Ce provider est instancié à la demande sur Dispatchers.IO par le dépôt
     * radar (injection dagger.Lazy) : l'accès à context.cacheDir ne bloque pas
     * le thread UI et n'entraîne pas de violation StrictMode.
     */
    @Provides
    @Singleton
    @RadarOkHttp
    fun provideRadarOkHttp(
        @ApplicationContext context: Context,
        client: OkHttpClient
    ): OkHttpClient {
        val diskCache = Cache(
            directory = File(context.cacheDir, "radar-http"),
            maxSize = 64L * 1024L * 1024L
        )
        if (BuildConfig.DEBUG) {
            Log.d("MeteoCompare/OSMCache", "INIT diskCache=64MiB thread=${Thread.currentThread().name}")
        }
        return client.newBuilder()
            .cache(diskCache)
            .apply {
                if (BuildConfig.DEBUG) addInterceptor(OsmCacheDiagnosticsInterceptor())
            }
            .build()
    }

    @Provides
    @Singleton
    @ForecastRetrofit
    fun provideForecastRetrofit(client: OkHttpClient, json: Json): Retrofit =
        Retrofit.Builder()
            .baseUrl("https://api.open-meteo.com/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    @Provides
    @Singleton
    @GeocodingRetrofit
    fun provideGeocodingRetrofit(client: OkHttpClient, json: Json): Retrofit =
        Retrofit.Builder()
            .baseUrl("https://geocoding-api.open-meteo.com/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    @Provides
    @Singleton
    @MarineRetrofit
    fun provideMarineRetrofit(client: OkHttpClient, json: Json): Retrofit =
        Retrofit.Builder()
            .baseUrl("https://marine-api.open-meteo.com/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    @Provides
    @Singleton
    @ArchiveRetrofit
    fun provideArchiveRetrofit(client: OkHttpClient, json: Json): Retrofit =
        Retrofit.Builder()
            // archive-api.open-meteo.com a un timeout plus généreux côté serveur
            // (peut prendre 1-3s pour 10 ans de données). Le client OkHttp partage
            // ses timeouts (15s) ce qui reste large.
            .baseUrl("https://archive-api.open-meteo.com/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    @Provides
    @Singleton
    @PreviousRunsRetrofit
    fun providePreviousRunsRetrofit(client: OkHttpClient, json: Json): Retrofit =
        Retrofit.Builder()
            .baseUrl("https://previous-runs-api.open-meteo.com/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    /** IEM METAR archive: the CSV response is read as is, without a converter. */
    @Provides
    @Singleton
    @MetarArchiveRetrofit
    fun provideMetarArchiveRetrofit(client: OkHttpClient): Retrofit =
        Retrofit.Builder()
            .baseUrl("https://mesonet.agron.iastate.edu/")
            .client(client)
            .build()

    @Provides
    @Singleton
    @MeteoCompareRetrofit
    fun provideMeteoCompareRetrofit(
        @MeteoCompareOkHttp client: OkHttpClient,
        json: Json
    ): Retrofit =
        Retrofit.Builder()
            .baseUrl(BuildConfig.METEOCOMPARE_BASE_URL)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    @Provides
    @Singleton
    fun provideOpenMeteoApi(@ForecastRetrofit retrofit: Retrofit): OpenMeteoApi =
        retrofit.create(OpenMeteoApi::class.java)

    @Provides
    @Singleton
    fun provideGeocodingApi(@GeocodingRetrofit retrofit: Retrofit): GeocodingApi =
        retrofit.create(GeocodingApi::class.java)

    @Provides
    @Singleton
    fun provideMarineApi(@MarineRetrofit retrofit: Retrofit): MarineApi =
        retrofit.create(MarineApi::class.java)

    @Provides
    @Singleton
    fun provideClimateArchiveApi(@ArchiveRetrofit retrofit: Retrofit): ClimateArchiveApi =
        retrofit.create(ClimateArchiveApi::class.java)

    @Provides
    @Singleton
    fun providePreviousRunsApi(@PreviousRunsRetrofit retrofit: Retrofit): PreviousRunsApi =
        retrofit.create(PreviousRunsApi::class.java)

    @Provides
    @Singleton
    fun provideElevationApi(@ForecastRetrofit retrofit: Retrofit): ElevationApi =
        retrofit.create(ElevationApi::class.java)

    @Provides
    @Singleton
    fun provideMetarArchiveApi(@MetarArchiveRetrofit retrofit: Retrofit): MetarArchiveApi =
        retrofit.create(MetarArchiveApi::class.java)

    @Provides
    @Singleton
    fun provideMeteoCompareApi(@MeteoCompareRetrofit retrofit: Retrofit): MeteoCompareApi =
        retrofit.create(MeteoCompareApi::class.java)
}

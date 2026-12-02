package com.meteocompare.app.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Réponse normalisée pour UN modèle météo.
 *
 * En production, elle est reconstruite depuis la réponse batched par
 * `BatchedForecastSplitter`, puis sérialisée telle quelle dans le cache Room.
 * Elle reste aussi compatible avec une réponse Open-Meteo mono-modèle non suffixée.
 *
 * `latitude`/`longitude` recopient la maille renvoyée par la réponse batched,
 * qui peut être absente (voir [BatchedForecastResponseDto]). Les rendre
 * nullables reste compatible avec les entrées de cache déjà écrites.
 */
@Serializable
data class ForecastResponseDto(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val timezone: String,
    val hourly: HourlyDto? = null,
    val daily: DailyDto? = null
)

@Serializable
data class HourlyDto(
    val time: List<String>,
    @SerialName("temperature_2m")
    val temperature2m: List<Double?>? = null,
    /** Derived thermal comfort index supplied by Open-Meteo, in °C. */
    @SerialName("apparent_temperature")
    val apparentTemperature: List<Double?>? = null,
    @SerialName("relative_humidity_2m")
    val relativeHumidity2m: List<Int?>? = null,
    @SerialName("dew_point_2m")
    val dewPoint2m: List<Double?>? = null,
    /** Mean sea-level atmospheric pressure, hPa (nullable for older caches). */
    @SerialName("pressure_msl")
    val pressureMsl: List<Double?>? = null,
    val precipitation: List<Double?>? = null,
    @SerialName("wind_speed_10m")
    val windSpeed10m: List<Double?>? = null,
    // WMO weather codes (0=clear, 3=overcast, 61=rain, 95=thunderstorm…)
    // Nullable + `= null` default : si une vieille entrée de cache JSON ne
    // contient pas ce champ (cache écrit avant l'ajout de la feature), kotlinx
    // remet null sans crasher, et le mapper renvoie une liste vide → l'UI ne
    // tente pas d'afficher d'icône. Pas besoin d'invalider le cache existant.
    @SerialName("weather_code")
    val weatherCode: List<Int?>? = null,
    // ─── Champs ajoutés pour enrichir l'UI ──────────────────────────────────
    // Tous nullables (défaut null) pour la SAME raison que weather_code : ne
    // pas invalider les caches existants ni bloquer si un modèle ne fournit
    // pas la variable (selon le modèle ou le produit demandé).
    @SerialName("wind_direction_10m")
    val windDirection10m: List<Int?>? = null,
    @SerialName("precipitation_probability")
    val precipitationProbability: List<Int?>? = null,
    @SerialName("cloud_cover")
    val cloudCover: List<Int?>? = null,
    @SerialName("cloud_cover_low")
    val cloudCoverLow: List<Int?>? = null,
    @SerialName("cloud_cover_mid")
    val cloudCoverMid: List<Int?>? = null,
    @SerialName("cloud_cover_high")
    val cloudCoverHigh: List<Int?>? = null,
    /** Forecast sunshine seconds over the preceding hour; null on unsupported models/caches. */
    @SerialName("sunshine_duration")
    val sunshineDuration: List<Double?>? = null,
    /** Forecast direct-normal solar irradiance (W/m²) averaged over the preceding hour. */
    @SerialName("direct_normal_irradiance")
    val directNormalIrradiance: List<Double?>? = null,
    /** Maximum des rafales à 10 m sur l’heure précédente, en unité vent demandée. */
    @SerialName("wind_gusts_10m")
    val windGusts10m: List<Double?>? = null,
    /** Optional instantaneous convective available potential energy (J/kg). */
    val cape: List<Double?>? = null
)

@Serializable
data class DailyDto(
    val time: List<String>,
    @SerialName("temperature_2m_max")
    val temperature2mMax: List<Double?>? = null,
    @SerialName("temperature_2m_min")
    val temperature2mMin: List<Double?>? = null,
    @SerialName("precipitation_sum")
    val precipitationSum: List<Double?>? = null,
    @SerialName("wind_speed_10m_max")
    val windSpeed10mMax: List<Double?>? = null,
    @SerialName("weather_code")
    val weatherCode: List<Int?>? = null,
    // Direction dominante du vent sur la journée telle que renvoyée par Open-Meteo.
    @SerialName("wind_direction_10m_dominant")
    val windDirection10mDominant: List<Int?>? = null,
    // Probabilité de précipitation MAX de la journée. On prend le max plutôt
    // que la moyenne parce que l'utilisateur veut savoir "y a-t-il UN moment
    // du jour à haut risque de pluie", pas "quelle est la probabilité moyenne
    // à toute heure".
    @SerialName("precipitation_probability_max")
    val precipitationProbabilityMax: List<Int?>? = null,
    /** Rafale maximale de la journée à 10 m. */
    @SerialName("wind_gusts_10m_max")
    val windGusts10mMax: List<Double?>? = null,
    /** Heures astronomiques locales renvoyées par Open-Meteo (ISO 8601 local). */
    val sunrise: List<String?>? = null,
    val sunset: List<String?>? = null
    // Note : pas de cloud_cover_mean demandé en daily Forecast API — on l'agrège
    // dans le domaine à partir des valeurs horaires du même jour.
)

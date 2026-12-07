package com.meteocompare.app.domain.model

import java.time.Instant
import java.time.LocalDate

/**
 * Série temporelle de prévisions issues d'UN modèle météo pour UNE ville.
 *
 * Les listes `hourly` et `daily` sont alignées avec leurs timestamps respectifs.
 * Les valeurs sont nullables : un modèle peut ne pas fournir une variable donnée,
 * ou une heure isolée peut manquer (interpolation Open-Meteo).
 */
data class ForecastSeries(
    val model: WeatherModel,
    val hourly: HourlyForecast,
    val daily: DailyForecast
)

data class HourlyForecast(
    val timestamps: List<Instant>,
    /** Température à 2m en °C. */
    val temperature2m: List<Double?>,
    /** Précipitations en mm (somme sur l'heure écoulée). */
    val precipitation: List<Double?>,
    /** Vitesse du vent MOYEN à 10m en km/h (à ne pas confondre avec les rafales). */
    val windSpeed10m: List<Double?>,
    /**
     * Code météo WMO (0=clair, 3=couvert, 61=pluie, 95=orage, etc.).
     * Open-Meteo: ciel/brouillard à cet instant, précipitations sur l’heure écoulée.
     * Vide si le modèle ne fournit pas la variable ou si le cache provient
     * d'une version antérieure de l'app — l'UI traite ce cas en n'affichant
     * simplement pas d'icône, sans erreur.
     */
    val weatherCode: List<Int?> = emptyList(),
    /**
     * Direction d'origine du vent à 10m, en degrés météorologiques
     * (0=Nord, 90=Est, 180=Sud, 270=Ouest — la direction D'OÙ souffle le vent).
     * Vide si le modèle ne fournit pas la variable ou cache pré-feature.
     */
    val windDirection10m: List<Int?> = emptyList(),
    /**
     * Probabilité de précipitation sur l'heure, 0-100%. Peut être absente
     * selon le modèle, l'horizon ou un ancien cache ; l'UI l'omet alors.
     */
    val precipitationProbability: List<Int?> = emptyList(),
    /**
     * Couverture nuageuse totale, 0-100%. Vide si non fourni par le modèle
     * ou cache antérieur à la feature.
     */
    val cloudCover: List<Int?> = emptyList(),
    /** Couverture des nuages bas, 0-100%. */
    val cloudCoverLow: List<Int?> = emptyList(),
    /** Couverture des nuages moyens, 0-100%. */
    val cloudCoverMid: List<Int?> = emptyList(),
    /** Couverture des nuages hauts, 0-100%. */
    val cloudCoverHigh: List<Int?> = emptyList(),
    /** Seconds of forecast sunshine in the preceding hour (WMO DNI > 120 W/m²). */
    val sunshineDuration: List<Double?> = emptyList(),
    /** Direct normal irradiance in W/m² averaged over the preceding hour. */
    val directNormalIrradiance: List<Double?> = emptyList(),
    /**
     * Rafales à 10 m en km/h : maximum observé/prévu sur l'heure précédente
     * selon la sémantique Open-Meteo. Vide si absent ou cache antérieur.
     */
    val windGusts10m: List<Double?> = emptyList(),
    /** Estimated apparent temperature from Open-Meteo; absent for older caches/models. */
    val apparentTemperature: List<Double?> = emptyList(),
    /** Mean sea-level pressure (hPa). Empty for models or caches without this field. */
    val pressureMsl: List<Double?> = emptyList(),
    /** Relative humidity at 2 m, 0–100 % (optional for cached/unsupported models). */
    val relativeHumidity2m: List<Int?> = emptyList(),
    /** Dew-point temperature in °C (optional for cached/unsupported models). */
    val dewPoint2m: List<Double?> = emptyList(),
    /** Instantaneous CAPE in J/kg; missing is not zero. */
    val cape: List<Double?> = emptyList()
) {
    val size: Int get() = timestamps.size

    // Forecast lists are read-only snapshots. Validate ordering once, lazily:
    // cached/imported series can contain gaps, duplicates or out-of-order rows.
    // The derived flag is not part of the data-class equality or copy contract.
    internal val orderedRandomAccess by lazy {
        timestamps is java.util.RandomAccess &&
            (1 until timestamps.size).all { timestamps[it - 1] <= timestamps[it] }
    }

    /** Same first-match semantics as List.indexOf, without scanning ordered series. */
    internal fun indexOfTimestamp(target: Instant): Int {
        if (!orderedRandomAccess) return timestamps.indexOf(target)
        val index = lowerBound(target)
        return if (index < timestamps.size && timestamps[index] == target) index else -1
    }

    private fun lowerBound(target: Instant): Int {
        var low = 0
        var high = timestamps.size
        // Lower bound, not binarySearch: duplicates must retain the first row.
        while (low < high) {
            val mid = low + (high - low) / 2
            if (timestamps[mid] < target) low = mid + 1 else high = mid
        }
        return low
    }

    /**
     * Visit only rows in the requested interval, in original list order.
     * Ordered snapshots cost O(log n + k) after the initial ordering check;
     * irregular/non-random-access snapshots retain the linear fallback.
     * Duplicates are deliberately preserved: each consumer has its own policy.
     */
    internal inline fun forEachTimestampInRange(
        start: Instant,
        end: Instant,
        includeEnd: Boolean = false,
        action: (index: Int, timestamp: Instant) -> Unit
    ) {
        if (end < start || (end == start && !includeEnd)) return
        if (orderedRandomAccess) {
            var index = lowerBound(start)
            while (index < timestamps.size) {
                val timestamp = timestamps[index]
                if (timestamp > end || (!includeEnd && timestamp == end)) break
                action(index, timestamp)
                index++
            }
        } else {
            timestamps.forEachIndexed { index, timestamp ->
                if (timestamp >= start && (timestamp < end || (includeEnd && timestamp == end))) {
                    action(index, timestamp)
                }
            }
        }
    }

    internal fun exactIndex(target: Instant): Int? =
        indexOfTimestamp(target).takeIf { it >= 0 }
}

data class DailyForecast(
    val dates: List<LocalDate>,
    /** Température maximale du jour en °C. */
    val tempMax: List<Double?>,
    /** Température minimale du jour en °C. */
    val tempMin: List<Double?>,
    /** Cumul de précipitations journalier en mm. */
    val precipitationSum: List<Double?>,
    /**
     * Vitesse maximale du vent MOYEN sur la journée à 10m en km/h.
     * IMPORTANT : c'est le max des vents horaires moyens, PAS les rafales
     * (`wind_gusts_10m_max` est stocké séparément dans [windGustsMax]).
     */
    val windSpeedMax: List<Double?>,
    /** Code météo WMO 4677 — défaut empty pour les caches antérieurs. */
    val weatherCode: List<Int?> = emptyList(),
    /**
     * Direction dominante du vent sur la journée, en degrés météorologiques,
     * telle que fournie par Open-Meteo.
     */
    val windDirection10mDominant: List<Int?> = emptyList(),
    /**
     * Probabilité MAX de précipitation sur la journée, 0-100%. On prend le
     * max journalier plutôt que la moyenne — le signal utile est "y a-t-il
     * un pic de risque de pluie", pas "quelle est la valeur moyenne".
     */
    val precipitationProbabilityMax: List<Int?> = emptyList(),
    /** Rafale maximale de la journée à 10 m en km/h. */
    val windGustsMax: List<Double?> = emptyList(),
    /** Lever/coucher du soleil fournis par Open-Meteo, convertis en instants absolus. */
    val sunrise: List<Instant?> = emptyList(),
    val sunset: List<Instant?> = emptyList()
    // Note : cloud_cover_mean n'est pas demandé côté Forecast API en daily —
    // l'application agrège la couverture horaire du même jour si nécessaire.
) {
    val size: Int get() = dates.size

    // Forecasts are read-only snapshots, like the hourly series. Preserve the
    // first row even for duplicated or unordered dates; copies get a new index.
    private val dateIndex by lazy {
        buildMap<LocalDate, Int> {
            dates.forEachIndexed { index, date -> if (date !in this) put(date, index) }
        }
    }

    internal fun indexOfDate(date: LocalDate): Int = dateIndex[date] ?: -1
}

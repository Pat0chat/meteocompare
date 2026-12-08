package com.meteocompare.app.domain.model

/**
 * Famille sémantique de temps observée/prévue.
 *
 * Open-Meteo expose les codes WMO 4677 (`weather_code`), une liste de ~30 valeurs
 * granulaires (0=clair, 51=bruine légère, 53=bruine modérée, 55=bruine forte…).
 * Pour un affichage iconique, ce niveau de détail est trop fin : on n'a ni
 * l'icônographie ni la place pour distinguer 3 nuances de bruine. On collapse
 * en familles qui correspondent chacune à une icône unique.
 *
 * Le mapping est volontairement conservateur :
 *   - 56/57 (verglas léger/fort) → FREEZING_RAIN, distinct de RAIN (icône
 *     différente possible — risque d'usage opérationnel : verglas = info
 *     critique pour la route)
 *   - 66/67 (pluie verglaçante) idem
 *   - 95/96/99 (orage avec ou sans grêle) → tous THUNDERSTORM (la grêle reste
 *     trop rare et trop locale pour mériter sa propre icône au niveau MVP)
 *
 * Voir https://open-meteo.com/en/docs (section "Weather variable documentation").
 */
enum class WeatherCondition {
    CLEAR,
    MAINLY_CLEAR,
    PARTLY_CLOUDY,
    VEILED,
    OVERCAST,
    FOG,
    DRIZZLE,
    RAIN,
    FREEZING_RAIN,
    SNOW,
    RAIN_SHOWERS,
    SNOW_SHOWERS,
    THUNDERSTORM,
    UNKNOWN,
    LIQUID_PRECIPITATION_UNCERTAIN,
    FROZEN_PRECIPITATION_UNCERTAIN,
    PRECIPITATION_TYPE_UNCERTAIN;

    /** Synthetic parent category, not an exact native WMO leaf. */
    val isGenericPrecipitation: Boolean
        get() = this == LIQUID_PRECIPITATION_UNCERTAIN || this == FROZEN_PRECIPITATION_UNCERTAIN ||
            this == PRECIPITATION_TYPE_UNCERTAIN

    /** Vrai pour les quatre états qui décrivent uniquement la nébulosité du ciel. */
    val isSky: Boolean
        get() = when (this) {
            CLEAR, MAINLY_CLEAR, PARTLY_CLOUDY, VEILED, OVERCAST -> true
            else -> false
        }

    /**
     * Rang de sévérité pour signaler les phénomènes notables, pas pour imposer un vainqueur.
     * Un phénomène plus gênant ne doit pas supplanter une majorité sèche.
     */
    val severityRank: Int
        get() = when (this) {
            CLEAR -> 0
            MAINLY_CLEAR -> 1
            PARTLY_CLOUDY -> 2
            VEILED -> 3
            OVERCAST -> 3
            FOG -> 4
            DRIZZLE -> 5
            RAIN_SHOWERS -> 6
            RAIN -> 7
            SNOW_SHOWERS -> 8
            SNOW -> 9
            FREEZING_RAIN -> 10
            THUNDERSTORM -> 11
            LIQUID_PRECIPITATION_UNCERTAIN, PRECIPITATION_TYPE_UNCERTAIN -> 5
            FROZEN_PRECIPITATION_UNCERTAIN -> 8
            UNKNOWN -> -1
        }

    companion object {
        /** Renvoie la famille de temps pour un code WMO. `null` → pas de donnée. */
        fun fromWmoCode(code: Int?): WeatherCondition? = when (code) {
            null -> null
            0 -> CLEAR
            1 -> MAINLY_CLEAR
            2 -> PARTLY_CLOUDY
            3 -> OVERCAST
            45, 48 -> FOG
            51, 53, 55 -> DRIZZLE
            56, 57 -> FREEZING_RAIN
            61, 63, 65 -> RAIN
            66, 67 -> FREEZING_RAIN
            71, 73, 75, 77 -> SNOW
            80, 81, 82 -> RAIN_SHOWERS
            85, 86 -> SNOW_SHOWERS
            95, 96, 99 -> THUNDERSTORM
            else -> UNKNOWN
        }

        /** A measurable warm precipitation amount can support generic rain only.
         * Neither amount nor 2m temperature identifies drizzle, showers or the
         * phase near freezing. Missing/invalid values do not produce a category.
         */
        fun inferFromPrecipAndTemp(precipMm: Double?, tempMinC: Double?): WeatherCondition? =
            if (precipMm != null && precipMm.isFinite() && precipMm > PrecipitationThresholds.HOURLY_OCCURRENCE_MM &&
                precipMm <= 1000.0 && tempMinC != null && tempMinC.isFinite() && tempMinC > 2.0) RAIN else null

        /**
         * Dérive une famille de ciel non pluvieux depuis une couverture
         * nuageuse 0-100 %. Le caller doit utiliser la couverture du MÊME
         * modèle et signaler qu'il s'agit d'une interprétation, pas d'un code
         * WMO journalier fourni tel quel.
         *
         * Seuils pédagogiques volontairement conservateurs pour éviter de
         * sur-classer un ciel encore percé d'éclaircies comme « couvert » :
         * <20 CLEAR, <45 MAINLY_CLEAR, <90 PARTLY_CLOUDY, sinon OVERCAST.
         * « Couvert » est volontairement réservé à une nébulosité quasi totale.
         * Cette méthode ne déduit jamais pluie, brouillard ou orage de la seule
         * nébulosité.
         */
        fun fromCloudCover(cloudCoverPct: Double): WeatherCondition = when {
            cloudCoverPct < 20.0 -> CLEAR
            cloudCoverPct < 45.0 -> MAINLY_CLEAR
            cloudCoverPct < 90.0 -> PARTLY_CLOUDY
            else                 -> OVERCAST
        }
    }
}

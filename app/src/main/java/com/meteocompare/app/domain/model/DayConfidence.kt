package com.meteocompare.app.domain.model

import java.time.LocalDate

enum class DivergentForecastDimension { TEMP_MAX, TEMP_MIN, PRECIPITATION_OCCURRENCE, PRECIPITATION_AMOUNT, WIND, GUSTS, PRECIPITATION_TYPE }

/**
 * Bundle des confidences pour un jour donné — c'est l'unité d'affichage
 * principale pour le résumé d'une ville.
 *
 * Tous les champs sont nullables car aucun modèle n'a peut-être de données
 * pour ce jour (rare mais possible aux limites d'horizon).
 */
data class DayConfidence(
    val date: LocalDate,
    val tempMax: ConfidenceScore?,
    val tempMin: ConfidenceScore?,
    val precipitation: PrecipitationConfidence?,
    val windMax: ConfidenceScore?,
    /** Rafales maximales à 10 m sur la journée, agrégées entre modèles. */
    val windGustMax: ConfidenceScore? = null,
    val dailyWetTypeConvergencePercent: Int? = null
) {
    /**
     * Score global de la journée — moyenne arithmétique des confidences disponibles.
     * Utile pour trier "jours les plus prévisibles" ou afficher un badge global.
     * Les rafales restent une information complémentaire du vent et ne modifient
     * pas ce score historique, afin de ne pas changer sa sémantique produit.
     */
    val overallPercent: Int?
        get() {
            val scores = listOfNotNull(
                tempMax?.convergencePercent,
                tempMin?.convergencePercent,
                precipitation?.convergencePercent,
                windMax?.convergencePercent
            )
            return if (scores.isEmpty()) null else scores.average().toInt()
        }

    /** Separate scenario and intensity; absent variables are not zero scores. */
    val occurrenceConvergencePercent: Int? get() = precipitation?.convergencePercent
    val intensityConvergencePercent: Int?
        get() = listOfNotNull(precipitation?.amountConvergencePercent, windGustMax?.convergencePercent)
            .takeIf { it.isNotEmpty() }?.average()?.toInt()
    val comprehensiveConvergencePercent: Int?
        get() = listOfNotNull(tempMax?.convergencePercent, tempMin?.convergencePercent,
            occurrenceConvergencePercent, precipitation?.amountConvergencePercent,
            windMax?.convergencePercent, windGustMax?.convergencePercent, dailyWetTypeConvergencePercent)
            .takeIf { it.isNotEmpty() }?.average()?.toInt()

    /** Descriptive warning threshold, not calibrated risk. Missing scores never trigger a warning. */
    val strongDivergences: List<DivergentForecastDimension>
        get() = listOf(
            DivergentForecastDimension.TEMP_MAX to tempMax?.convergencePercent,
            DivergentForecastDimension.TEMP_MIN to tempMin?.convergencePercent,
            DivergentForecastDimension.PRECIPITATION_OCCURRENCE to occurrenceConvergencePercent,
            DivergentForecastDimension.PRECIPITATION_AMOUNT to precipitation?.amountConvergencePercent,
            DivergentForecastDimension.WIND to windMax?.convergencePercent,
            DivergentForecastDimension.GUSTS to windGustMax?.convergencePercent,
            DivergentForecastDimension.PRECIPITATION_TYPE to dailyWetTypeConvergencePercent
        ).filter { (_, score) -> score != null && score <= 40 }
            .sortedBy { it.second }.map { it.first }

    /** Nom explicite consensus robuste : dispersion actuelle, pas probabilité de justesse. */
    val convergencePercent: Int? get() = overallPercent

}

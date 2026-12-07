package com.meteocompare.app.ui.citydetail

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.graphics.Color
import com.meteocompare.app.ui.theme.precipitationMetricAccent
import com.meteocompare.app.ui.theme.temperatureMetricAccent
import com.meteocompare.app.ui.theme.windMetricAccent

/**
 * Métrique visualisée par la bande de convergence horaire.
 *
 *   - [TEMPERATURE] : température à 2m en °C. Métrique historique et défaut
 *     de l'app — c'est celle qui a toujours été rendue avant l'ajout du
 *     sélecteur multi-métriques.
 *   - [PRECIPITATION] : précipitations en mm sur l’heure. La bande représente
 *     l'amplitude min/max des modèles ; le trait pointillé "repère historique 10 ans"
 *     est aplati car les repères historiques sont journalières.
 *   - [WIND] : vent moyen à 10m en km/h (pas les rafales — cf. section_wind).
 *
 *   - [CLOUD] : couverture nuageuse totale (0–100 %).
 *
 * Le [Saver] permet de survivre à la rotation et au dark-mode toggle. On
 * sérialise via `name` plutôt qu'ordinal pour rester robuste à une future
 * réorganisation de l'enum — sinon un vieux Bundle contenant "0" pourrait
 * pointer sur PRECIPITATION après un swap.
 */
enum class ConfidenceMetric {
    TEMPERATURE,
    PRECIPITATION,
    WIND,
    CLOUD;

    companion object {
        val Saver: Saver<ConfidenceMetric, String> = Saver(
            save = { it.name },
            restore = { runCatching { valueOf(it) }.getOrDefault(TEMPERATURE) }
        )
    }
}

/** Source unique de l'accent d'une courbe ou d'un contrôle de métrique. */
@Composable
@ReadOnlyComposable
internal fun ConfidenceMetric.accentColor(): Color = when (this) {
    ConfidenceMetric.TEMPERATURE -> temperatureMetricAccent()
    ConfidenceMetric.PRECIPITATION -> precipitationMetricAccent()
    ConfidenceMetric.WIND -> windMetricAccent()
    ConfidenceMetric.CLOUD -> MaterialTheme.colorScheme.primary
}

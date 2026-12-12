package com.meteocompare.app.ui.citylist

import androidx.annotation.StringRes
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ForecastEngineContext
import com.meteocompare.app.domain.model.DayConfidence
import com.meteocompare.app.domain.model.VigilanceForecast
import com.meteocompare.app.domain.model.VigilanceColor
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.model.UvForecast
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.WeatherScenario
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * État affichable de la liste des villes favorites.
 *
 * On ne porte PAS le booléen `isLoading` global : chaque ville a son propre état
 * (Loading / Loaded / Error) car les fetches sont parallèles et indépendants.
 * Ça évite le bug typique "on bloque l'écran tant que la requête la plus lente
 * n'est pas finie".
 */
data class CityListUiState(
    val items: List<CityCardState> = emptyList(),
    val isRefreshing: Boolean = false,
    val isOnline: Boolean = true
) {
    val isEmpty: Boolean get() = items.isEmpty()
}

/**
 * Condition qui pilote l'accent de l'écran d'accueil.
 *
 * Sur tablette, la ville sélectionnée fournit le contexte. Sur téléphone, la
 * première favorite chargée est utilisée. Une sélection encore en chargement
 * ne doit pas reprendre par erreur la couleur d'une autre ville.
 */
internal fun CityListUiState.weatherAccentCondition(
    selectedCityId: String?
): WeatherCondition? {
    if (selectedCityId != null) {
        val selectedForecast = items
            .firstOrNull { it.city.id == selectedCityId }
            ?.forecast
        return (selectedForecast as? ForecastState.Loaded)?.currentCondition
    }

    return items.asSequence()
        .mapNotNull { it.forecast as? ForecastState.Loaded }
        .mapNotNull(ForecastState.Loaded::currentCondition)
        .firstOrNull()
}

data class CityCardState(
    val city: City,
    val forecast: ForecastState,
    /** Vigilance officielle Météo-France (jaune ou plus affichée dans la card). */
    val vigilance: VigilanceForecast? = null,
    val isMarineLoading: Boolean = false,
    val uvForecast: UvForecast? = null
)

/** Reuse the same non-expired official alerts as the expanded card.
 * Do not display a level for a foreign city, a green status or missing data.
 * This projection does not perform network or forecast calculations.
 */
internal fun CityCardState.compactVigilanceLevel(): VigilanceColor? =
    if (city.isFrenchLocation) {
        vigilance?.maxAlertColor?.takeIf { it != VigilanceColor.GREEN }
    } else null

/** References to the exact immutable inputs used for this Home calculation.
 * No copy of the source arrays and no export computation on the display path. */
data class HomeForecastExportSnapshot(
    val forecast: CityForecast,
    val engineContext: ForecastEngineContext
)

sealed interface ForecastState {
    data object Loading : ForecastState
    /**
     * @param currentTemp centrale du moteur sélectionné à l'échéance horaire
     *   de référence. Un modèle sans timestamp exact à cette échéance est exclu
     *   du consensus. Null si aucune donnée horaire exploitable n'est disponible.
     * @param currentCondition famille de temps actuelle (vote selon la
     *   stratégie de pondération configurée). Null si aucun signal exploitable.
     * @param currentCloudCover couverture nuageuse "maintenant" (0-100),
     *   agrégée entre modèles. Alimente le badge "70% couvert" sur la CityCard
     *   quand la condition courante est cloudy/overcast. Null si non disponible
     *   (cache pré-feature ou modèles sans cloud_cover).
     * @param fetchedAt horodatage de la dernière écriture cache ou fetch
     *   réseau. Null quand la donnée provient d'un cache pré-feature — la
     *   CityCard omet alors le caption "il y a X".
     * @param calculatedAt instant auquel les champs dépendant de « maintenant »
     *   ont été calculés. Distinct de [fetchedAt] : il avance localement sans
     *   téléchargement afin que la carte change d'heure au bon moment.
     * @param next24hTemps températures agrégées entre modèles pour les 24
     *   prochaines échéances horaires (index 0 = heure locale la plus proche,
     *   index 23 = +23h). Alimente
     *   [MiniForecastStrip]. Peut contenir des null pour les heures manquantes
     *   (fin de fenêtre pour AROME HD par exemple).
     * @param next24hPrecipProb probabilités de précipitation agrégées (0-100)
     *   pour les 24 prochaines heures, alignées sur [next24hTemps]. Détermine
     *   l’intensité de bleu des points pluie du [MiniForecastStrip].
     * @param next24hPrecipMm quantité centrale de précipitation (mm/h), alignée
     *   sur [next24hTemps]. Détermine la taille des points pluie : plus le point
     *   est gros, plus le cumul horaire prévu est important.
     * @param next24hConditions condition météo de consensus pour chacune des
     *   24 heures. Alimente les icônes de la mini-timeline sans recalcul UI.
     * @param hourlyStartTime moment de la première heure de [next24hTemps],
     *   exprimé dans le fuseau de la ville (pas du device). Sert à afficher
     *   les ancres horaires intégrées à la strip ("15h ... 21h ... 03h"). Null si
     *   la ville n'a pas de fuseau connu ou si le cache est pré-feature.
     * @param sunrise heure de lever du soleil pour la ville aujourd'hui, dans
     *   son fuseau. Provient en priorité d'Open-Meteo ; le calcul local
     *   [com.meteocompare.app.domain.util.SolarTimes] sert de fallback pour les
     *   anciens caches/réponses partielles. Null en région polaire.
     * @param sunset heure de coucher, mêmes contraintes que [sunrise].
     */
    data class Loaded(
        val today: DayConfidence,
        val currentTemp: Double?,
        /** Open-Meteo derived apparent temperature, optional for legacy caches. */
        val apparentTemp: Double? = null,
        val currentCondition: WeatherCondition? = null,
        val currentConditionDecision: ConditionDecision? = null,
        val currentCloudCover: Int? = null,
        val fetchedAt: Instant? = null,
        val calculatedAt: Instant? = null,
        /** Modèles demandés, y compris ceux connus indisponibles/hors zone. */
        val sourceModels: Set<WeatherModel> = emptySet(),
        // ─── Nouveautés pour la home enrichie ────────────────────────────
        val next24hTemps: List<Double?> = emptyList(),
        val next24hPrecipProb: List<Int?> = emptyList(),
        val next24hPrecipMm: List<Double?> = emptyList(),
        val next24hConditions: List<WeatherCondition?> = emptyList(),
        val next24hConditionDiagnostics: List<ConditionDecision> = emptyList(),
        /** Per-hour estimated clear-sky-equivalent hours (0..1). */
        val next24hSunshineHours: List<Double?> = emptyList(),
        /** Regroupement pédagogique des modèles sur les 12 prochaines heures. */
        val next12hScenarios: List<WeatherScenario> = emptyList(),
        val hourlyStartTime: LocalDateTime? = null,
        /** Instant réel de la première échéance pour gérer les changements d'heure. */
        val hourlyStartInstant: Instant? = null,
        val sunrise: LocalTime? = null,
        val sunset: LocalTime? = null,
        val windDirectionDeg: Int? = null,
        /** Consensus for the presentation hour; absent in legacy caches. */
        val currentDewPointC: Double? = null,
        val exportSnapshot: HomeForecastExportSnapshot? = null,
        val next24hSunshineUncertain: List<Boolean> = emptyList()
    ) : ForecastState
    data class Error(
        val message: String? = null,
        @param:StringRes val messageRes: Int? = null
    ) : ForecastState
}

/**
 * État de la feuille d'ajout de ville. Séparé du UiState principal car son cycle
 * de vie est indépendant (le BottomSheet peut être ouvert/fermé sans toucher
 * à la liste).
 */
data class AddCityUiState(
    val query: String = "",
    val results: List<City> = emptyList(),
    val isSearching: Boolean = false,
    val error: String? = null
)

package com.meteocompare.app.widget

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.meteocompare.app.R

/**
 * Clés de persistence des paramètres par-widget.
 *
 * ─── Où sont stockées ces prefs ? ────────────────────────────────────────
 * Glance stocke ces prefs dans un DataStore Preferences séparé pour chaque
 * widgetId, via [PreferencesGlanceStateDefinition]. Deux conséquences :
 *   - Chaque widget posé sur l'écran d'accueil a sa propre config indépendante
 *     (ville, couleurs, opacité). Deux widgets peuvent afficher deux villes
 *     différentes avec deux thèmes de couleur différents.
 *   - Ces prefs sont différentes des UserPreferences (Settings de l'app).
 *     Le modèle utilisateur, l'intervalle de rafraîchissement, la langue,
 *     etc. vivent dans UserPreferencesRepository — les prefs ci-dessous ne
 *     concernent que le RENDU de ce widget spécifique.
 */
internal object WidgetPreferences {
    /** Id de la ville favorite affichée par ce widget. Null = pas configuré. */
    val CityIdKey = stringPreferencesKey("widget_city_id")

    /** Opacité du fond en pourcentage entier, 0..100. 100 par défaut pour un rendu Material 3 net. */
    val OpacityPctKey = intPreferencesKey("widget_opacity_pct")

    /**
     * Mode d'affichage de la ligne du bas dans le layout 4×2. Persisté comme
     * String (nom de l'enum) pour rester lisible en cas de migration ; int
     * aurait été plus compact mais introduit un couplage fragile.
     */
    val ForecastModeKey = stringPreferencesKey("widget_forecast_mode")

    /** The current-weather header is visible by default for existing widget instances. */
    val ShowCurrentConditionsKey = booleanPreferencesKey("widget_show_current_conditions")
    const val DEFAULT_SHOW_CURRENT_CONDITIONS = true

    /** Presentation only; hiding the action does not change location refresh policy. */
    val ShowLocationRefreshKey = booleanPreferencesKey("widget_show_location_refresh")
    const val DEFAULT_SHOW_LOCATION_REFRESH = true

    /**
     * Refresh tick — timestamp (ms epoch) de la dernière demande de refresh
     * automatique par [WidgetRefreshWorker]. Utilisé comme clé du
     * `LaunchedEffect` dans le widget pour reconstruire les données affichées.
     * Le repository décide séparément si cette reconstruction reste cache-only.
     */
    val RefreshTickKey = longPreferencesKey("widget_refresh_tick")

    /**
     * Dernière reconstruction RemoteViews réellement envoyée au launcher.
     * Le worker s'en sert pour dédupliquer les callbacks périodiques et système
     * qui tombent dans le même bucket de quinze minutes.
     */
    val LastDispatchAtKey = longPreferencesKey("widget_last_dispatch_at")

    /**
     * Couleur de fond custom, encodée en ARGB Int (compatible
     * `android.graphics.Color`).
     *
     * ─── Sémantique de "absent" ─────────────────────────────────────────
     * Si cette clé N'EST PAS présente dans les prefs, le widget retombe sur
     * les couleurs Material (primaryContainer light/dark selon le thème
     * système). C'est le comportement historique et le défaut.
     *
     * Si la clé EST présente, sa valeur override la couleur Material —
     * l'opacité ([OpacityPctKey]) reste appliquée par-dessus.
     *
     * Pourquoi un sentinel-null plutôt qu'un booléen `useCustomColors` +
     * une valeur systématiquement présente ? Deux raisons :
     *   1. Moins de clés = moins d'états incohérents possibles (impossible
     *      d'avoir "useCustom=true mais color=null").
     *   2. Une migration future peut retirer les clés pour revenir au défaut
     *      sans avoir à gérer un état "custom activé mais valeur invalide".
     */
    val BackgroundColorKey = intPreferencesKey("widget_bg_color_argb")

    /**
     * Couleur du texte custom, encodée en ARGB Int.
     *
     * Sémantique identique à [BackgroundColorKey] : absent = comportement
     * historique (onPrimaryContainer selon thème), présent = override.
     *
     * Note : à défaut de couleur texte custom mais AVEC une couleur bg
     * custom, on calcule automatiquement une couleur texte contrastée
     * (blanc ou noir selon la luminance du fond). Voir la logique de
     * résolution dans [MeteoWidget.WidgetContent].
     */
    val TextColorKey = intPreferencesKey("widget_text_color_argb")

    /** Forme externe : clé facultative pour conserver l'arrondi des widgets existants. */
    val CornerStyleKey = stringPreferencesKey("widget_corner_style")
    /** Rayon libre en dp, utilisé uniquement en mode CUSTOM. */
    val CornerRadiusDpKey = intPreferencesKey("widget_corner_radius_dp")
    /** Espacement ENTRE le bord coloré et le contenu, jamais une marge extérieure. */
    val ContentSpacingKey = stringPreferencesKey("widget_content_spacing")

    /** Typography belongs to each widget instance, not to global app settings. */
    val TextSizePctKey = intPreferencesKey("widget_text_size_pct")
    val AutoTextSizeKey = booleanPreferencesKey("widget_text_size_auto")
    const val DEFAULT_TEXT_SIZE_PCT = 100
    const val MIN_TEXT_SIZE_PCT = 85
    const val MAX_TEXT_SIZE_PCT = 140
    const val DEFAULT_AUTO_TEXT_SIZE = true

    const val DEFAULT_CORNER_RADIUS_DP = 24
    const val MAX_CORNER_RADIUS_DP = 64

    const val DEFAULT_OPACITY_PCT = 100

    /**
     * Défaut = HOURLY : les prochaines heures sont le signal le plus
     * actionnable pour un widget consulté en cours de journée. Les modes
     * convergence restent opt-in — plus abstraits, ils demandent une lecture
     * intentionnelle plutôt qu'un coup d'œil rapide.
     */
    val DEFAULT_FORECAST_MODE = ForecastMode.HOURLY
}

/** Le défaut ROUNDED conserve le comportement historique de tous les widgets installés. */
/** ROUNDED et SQUARE restent stables pour les widgets déjà installés. */
internal enum class WidgetCornerStyle {
    ROUNDED, SQUARE, SOFT, PILL, CUSTOM;

    companion object {
        fun fromStored(value: String?): WidgetCornerStyle =
            entries.firstOrNull { it.name == value } ?: ROUNDED
    }
}

internal enum class WidgetContentSpacing {
    LARGE, NORMAL, COMPACT, NONE;

    companion object {
        fun fromStored(value: String?): WidgetContentSpacing =
            entries.firstOrNull { it.name == value } ?: NORMAL
    }
}

/**
 * Contenu de la zone des prévisions lorsque le widget est assez haut.
 *
 *   - [HOURLY] : jusqu'à 5 prévisions horaires (labels "14h", "15h", …).
 *     Signal le plus actionnable à courte échéance.
 *   - [DAILY] : jusqu'à 5 prévisions journalières ("Lun", "Mar", …).
 *   - [CONFIDENCE_ALL] : deux bandes synchronisées sur cinq jours pour la
 *     température et la pluie.
 *   - Les trois valeurs `CONFIDENCE_*` historiques sont uniquement conservées
 *     pour migrer les widgets existants vers [CONFIDENCE_ALL].
 *
 * Sealed via enum plutôt que sealed class : pas de données associées, juste
 * un discriminant simple. La persistance stocke `name` (String), la lecture
 * fait `runCatching { valueOf(...) }` pour tolérer une clé inconnue en cache
 * (retombe sur le défaut sans crash).
 */
internal enum class ForecastMode {
    HOURLY,
    DAILY,
    /**
     * Vue synthétique qui superpose les deux indicateurs de convergence :
     * température et précipitations. C'est l'unique choix exposé dans
     * la configuration du widget.
     */
    CONFIDENCE_ALL,
    /** Anciennes valeurs conservées uniquement pour relire les widgets existants. */
    CONFIDENCE_TEMPERATURE,
    CONFIDENCE_PRECIPITATION,
    CONFIDENCE_WIND,
    /**
     * Mini prévision 12h : grille de deux lignes × six heures, avec heure,
     * température, accent thermique et risque de pluie dans chaque cellule.
     * Rendu via Bitmap ([WidgetMiniForecastRenderer]). Uniquement pertinent
     * pour les rendus disposant de deux rangées.
     */
    MINI_FORECAST_12H,
    /**
     * Variante plus graphique de la vue 12 h : deux bandes heatmap
     * synchronisées (température / pluie) avec un tracé de tendance.
     * Même pipeline de données que [MINI_FORECAST_12H], mais rendu plus
     * compact et plus “chart”.
     */
    HEATMAP_CHART_12H,
    /**
     * Variante encore plus graphique : heatmap + icônes météo + courbe de
     * tendance plus marquée pour un rendu plus moderne.
     */
    HEATMAP_TREND_12H
}

/**
 * Helper : cette mode affiche-t-elle une bande de convergence (vs une prévision
 * discrète 5 items) ? Sert dans le widget pour choisir le layout du bas.
 */
internal fun ForecastMode.isConfidenceBand(): Boolean = when (this) {
    ForecastMode.CONFIDENCE_ALL,
    ForecastMode.CONFIDENCE_TEMPERATURE,
    ForecastMode.CONFIDENCE_PRECIPITATION,
    ForecastMode.CONFIDENCE_WIND -> true
    ForecastMode.HOURLY,
    ForecastMode.DAILY,
    ForecastMode.MINI_FORECAST_12H,
    ForecastMode.HEATMAP_CHART_12H,
    ForecastMode.HEATMAP_TREND_12H -> false
}

/**
 * Migre à la volée les trois anciens choix séparés vers la vue combinée.
 * Les noms historiques restent dans l'enum pour que `valueOf` puisse relire
 * les préférences de widgets déjà installés sans les casser.
 */
internal fun ForecastMode.normalized(): ForecastMode = when (this) {
    ForecastMode.CONFIDENCE_TEMPERATURE,
    ForecastMode.CONFIDENCE_PRECIPITATION,
    ForecastMode.CONFIDENCE_WIND -> ForecastMode.CONFIDENCE_ALL
    else -> this
}

/**
 * Helper : cette mode nécessite-t-elle un rendu Bitmap custom (mini forecast) ?
 * Introduit avec MINI_FORECAST_12H — pour distinguer du confidence strip qui
 * lui est fait avec des Box Glance colorées.
 */
internal fun ForecastMode.isMiniForecast(): Boolean =
    this == ForecastMode.MINI_FORECAST_12H

internal fun ForecastMode.isHeatmapChartForecast(): Boolean =
    this == ForecastMode.HEATMAP_CHART_12H || this == ForecastMode.HEATMAP_TREND_12H

internal fun ForecastMode.isModernHeatmapChartForecast(): Boolean =
    this == ForecastMode.HEATMAP_TREND_12H

/** Les deux variantes 12 h partagent le même pipeline de données + bitmap. */
internal fun ForecastMode.usesTwelveHourBitmapForecast(): Boolean =
    isMiniForecast() || isHeatmapChartForecast()

// ═══════════════════════════════════════════════════════════════════════════
//  Palette de couleurs proposée dans la config activity
// ═══════════════════════════════════════════════════════════════════════════

/**
 * Une couleur préréglée présentée dans la palette de la config activity.
 *
 * @property argb valeur ARGB Int à persister dans les prefs. `null` = option
 *   "Auto" (le widget retombe sur ses couleurs Material historiques).
 * @property labelRes clé strings.xml pour l'accessibilité (contentDescription
 *   et TalkBack). Pas affichée visuellement — le chip lui-même est un carré
 *   coloré, l'label serait redondant à l'œil et occuperait de l'espace.
 *
 * Le champ argb est nullable spécifiquement pour représenter "Auto" en
 * première position de la palette sans avoir besoin d'un discriminant
 * séparé. Le code de rendu du chip fait un `if (color.argb == null)` pour
 * dessiner l'état "Auto" (motif damier ou icône) au lieu d'un swatch plein.
 */
internal data class WidgetColorOption(
    val argb: Int?,
    val labelRes: Int
)

/**
 * Palette de fonds et de couleurs texte proposée dans la config activity.
 *
 * ─── Choix des couleurs ─────────────────────────────────────────────────
 * Priorité aux couleurs qui restent lisibles avec du texte contrasté auto
 * (voir logique de contraste dans [MeteoWidget]) sur la variété typique
 * des wallpapers Android : photos sombres, gradients clairs, unis vifs.
 *
 * Les pastilles prédéfinies restent proposées pour la compatibilité, et
 * le sélecteur HSV permet maintenant n'importe quelle couleur opaque.
 * Les valeurs persistées restent exactement les mêmes ARGB Int qu'avant.
 *
 * Note : les Ints ARGB sont exprimés avec `0xFF` en byte alpha — c'est
 * l'opacité de la couleur BASE. L'opacité utilisateur ([OpacityPctKey])
 * est appliquée PAR-DESSUS via `.copy(alpha = ...)` au moment du rendu,
 * donc mettre 0xFF ici ne fige pas le fond opaque — l'utilisateur peut
 * toujours choisir 20% dans le slider et le widget devient semi-transparent.
 */
internal object WidgetColorPalette {
    /**
     * Fonds proposés. L'ordre a un sens éditorial :
     *   1. Auto — cible principale pour l'utilisateur type "je veux que ça
     *      s'accorde avec le thème système", mise en avant en tête de liste.
     *   2. Blanc / Noir — les deux neutres extrêmes qui donnent le plus
     *      grand contraste texte, marchent sur presque tous les wallpapers.
     *   3. Couleurs vives (bleu, teal, vert, orange, rouge, violet) —
     *      ordre standard de la roue chromatique pour une navigation
     *      visuelle naturelle.
     */
    val Backgrounds: List<WidgetColorOption> = listOf(
        WidgetColorOption(argb = null, labelRes = R.string.widget_color_auto),
        WidgetColorOption(argb = 0xFFFAFAFA.toInt(), labelRes = R.string.widget_color_white),
        WidgetColorOption(argb = 0xFF212121.toInt(), labelRes = R.string.widget_color_black),
        WidgetColorOption(argb = 0xFF1976D2.toInt(), labelRes = R.string.widget_color_blue),
        WidgetColorOption(argb = 0xFF00796B.toInt(), labelRes = R.string.widget_color_teal),
        WidgetColorOption(argb = 0xFF388E3C.toInt(), labelRes = R.string.widget_color_green),
        WidgetColorOption(argb = 0xFFF57C00.toInt(), labelRes = R.string.widget_color_orange),
        WidgetColorOption(argb = 0xFFC62828.toInt(), labelRes = R.string.widget_color_red),
        WidgetColorOption(argb = 0xFF7B1FA2.toInt(), labelRes = R.string.widget_color_purple)
    )

    /**
     * Couleurs texte proposées. Palette VOLONTAIREMENT plus courte que celle
     * du fond :
     *
     *   - "Auto" fait 90% du boulot bien : blanc sur fond sombre, noir sur
     *     fond clair, calculé par luminance. La plupart des users ne
     *     changeront jamais cette option.
     *   - Les couleurs vives comme texte sont rarement souhaitables — dans
     *     un widget qui doit rester lisible, du texte rouge sur fond bleu
     *     est illisible. On offre uniquement les neutres (blanc, noir, +
     *     deux gris) pour laisser un peu de flexibilité sans encourager les
     *     combos illisibles.
     *
     * Si l'utilisateur choisit Auto pour le texte MAIS un fond custom, le
     * code de rendu utilise la luminance du fond custom pour décider
     * blanc/noir automatiquement.
     */
    val Texts: List<WidgetColorOption> = listOf(
        WidgetColorOption(argb = null, labelRes = R.string.widget_color_auto),
        WidgetColorOption(argb = 0xFFFFFFFF.toInt(), labelRes = R.string.widget_color_white),
        WidgetColorOption(argb = 0xFF000000.toInt(), labelRes = R.string.widget_color_black),
        WidgetColorOption(argb = 0xFFEEEEEE.toInt(), labelRes = R.string.widget_color_light_grey),
        WidgetColorOption(argb = 0xFF424242.toInt(), labelRes = R.string.widget_color_dark_grey)
    )
}

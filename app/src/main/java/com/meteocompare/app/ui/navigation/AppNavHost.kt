package com.meteocompare.app.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationCity
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.meteocompare.app.R
import com.meteocompare.app.ui.citydetail.CityDetailScreen
import com.meteocompare.app.ui.citydetail.confidence.ConfidenceExplanationScreen
import com.meteocompare.app.ui.citylist.CityListScreen
import com.meteocompare.app.ui.citylist.CityListViewModel
import com.meteocompare.app.ui.citylist.resolveExpandedCityId
import com.meteocompare.app.ui.components.AppToastLayer
import com.meteocompare.app.ui.enginecomparison.EngineComparisonScreen
import com.meteocompare.app.ui.graphicview.GraphicForecastScreen
import com.meteocompare.app.ui.meteogram.MeteogramScreen
import com.meteocompare.app.ui.help.HowItWorksScreen
import com.meteocompare.app.ui.localitycompare.LocalityCompareScreen
import com.meteocompare.app.ui.radar.RadarScreen
import com.meteocompare.app.ui.settings.SettingsScreen

/** Largeur Material 3 « expanded », adaptée à deux volets réellement lisibles. */
internal val TABLET_TWO_PANE_MIN_WIDTH = 840.dp

private val TABLET_LIST_PANE_MIN_WIDTH = 340.dp
private val TABLET_LIST_PANE_MAX_WIDTH = 420.dp

internal const val TAG_TABLET_LAYOUT = "tablet_master_detail"
internal const val TAG_TABLET_LIST_PANE = "tablet_city_list_pane"
internal const val TAG_TABLET_DETAIL_PANE = "tablet_city_detail_pane"
internal const val TAG_TABLET_DETAIL_PLACEHOLDER = "tablet_city_detail_placeholder"

internal fun shouldUseTabletLayout(availableWidth: Dp): Boolean =
    availableWidth >= TABLET_TWO_PANE_MIN_WIDTH

internal fun tabletListPaneWidth(availableWidth: Dp): Dp =
    (availableWidth * 0.34f).coerceIn(
        minimumValue = TABLET_LIST_PANE_MIN_WIDTH,
        maximumValue = TABLET_LIST_PANE_MAX_WIDTH
    )

/**
 * Navigation adaptative : parcours plein écran sur téléphone, maître-détail sur
 * les fenêtres expanded (tablette, grand pliable ou fenêtre redimensionnée).
 */
@Composable
fun AppNavHost(notificationCity: String? = null, onNotificationCityConsumed: () -> Unit = {}) {
    AppToastLayer(
        modifier = Modifier.semantics { testTagsAsResourceId = true }
    ) {
        AdaptiveNavigationContent(
            phoneContent = { PhoneAppNavHost(notificationCity, onNotificationCityConsumed) },
            tabletContent = { TabletAppNavHost(notificationCity, onNotificationCityConsumed) },
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
internal fun AdaptiveNavigationContent(
    phoneContent: @Composable () -> Unit,
    tabletContent: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier) {
        if (shouldUseTabletLayout(maxWidth)) {
            tabletContent()
        } else {
            phoneContent()
        }
    }
}

@Composable
private fun PhoneAppNavHost(notificationCity: String?, onNotificationCityConsumed: () -> Unit) {
    val navController = rememberNavController()
    LaunchedEffect(notificationCity) {
        if (notificationCity != null) {
            navController.navigate(Destinations.cityDetail(notificationCity)) {
                popUpTo(Destinations.CITY_LIST)
                launchSingleTop = true
            }
            onNotificationCityConsumed()
        }
    }

    NavHost(
        navController = navController,
        startDestination = Destinations.CITY_LIST
    ) {
        composable(Destinations.CITY_LIST) {
            CityListScreen(
                onCityClick = { cityId ->
                    navController.navigate(Destinations.cityDetail(cityId))
                },
                onGraphicViewClick = { cityId ->
                    navController.navigate(Destinations.graphicView(cityId))
                },
                onRadarClick = { cityId ->
                    navController.navigate(Destinations.radar(cityId))
                },
                onSettingsClick = {
                    navController.navigate(Destinations.SETTINGS)
                },
                onHelpClick = {
                    navController.navigate(Destinations.HELP)
                },
                onCompareClick = { navController.navigate(Destinations.LOCALITY_COMPARE) }
            )
        }

        commonFullScreenDestinations(navController)
        detailDestinations(
            navController = navController,
            showDetailBackButton = true
        )
    }
}

@Composable
private fun TabletAppNavHost(notificationCity: String?, onNotificationCityConsumed: () -> Unit) {
    val navController = rememberNavController()
    LaunchedEffect(notificationCity) {
        if (notificationCity != null) navController.popBackStack(Destinations.CITY_LIST, inclusive = false)
    }

    NavHost(
        navController = navController,
        startDestination = Destinations.CITY_LIST
    ) {
        composable(Destinations.CITY_LIST) {
            TabletHomeScreen(
                notificationCity = notificationCity,
                onNotificationCityConsumed = onNotificationCityConsumed,
                onCompareClick = { navController.navigate(Destinations.LOCALITY_COMPARE) },
                onSettingsClick = {
                    navController.navigate(Destinations.SETTINGS)
                },
                onHelpClick = {
                    navController.navigate(Destinations.HELP)
                }
            )
        }

        commonFullScreenDestinations(navController)
    }
}

/**
 * Le ViewModel de la liste reste attaché à la destination Home. Le détail a son
 * propre NavHost afin que les écrans « confiance » et « comparaison » restent
 * dans le volet droit sans faire disparaître la colonne de localités.
 */
@Composable
private fun TabletHomeScreen(
    onCompareClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onHelpClick: () -> Unit,
    cityListViewModel: CityListViewModel = hiltViewModel(),
    notificationCity: String? = null,
    onNotificationCityConsumed: () -> Unit = {}
) {
    val listState by cityListViewModel.uiState.collectAsStateWithLifecycle()
    val homeExpansion by cityListViewModel.homeExpansion.collectAsStateWithLifecycle()
    val availableCityIds = listState.items.map { it.city.id }
    LaunchedEffect(notificationCity, availableCityIds, homeExpansion.isReady) {
        if (notificationCity != null && homeExpansion.isReady && notificationCity in availableCityIds) {
            cityListViewModel.onHomeCityExpanded(notificationCity)
            onNotificationCityConsumed()
        }
    }
    var directCityId by rememberSaveable { mutableStateOf<String?>(null) }
    var directDestination by rememberSaveable { mutableStateOf<String?>(null) }
    var directRequest by rememberSaveable { mutableIntStateOf(0) }
    var handledDirectRequest by rememberSaveable { mutableIntStateOf(0) }

    if (!homeExpansion.isReady) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    TabletMasterDetailContent(
        availableCityIds = availableCityIds,
        homeExpandedCityId = homeExpansion.expandedCityId,
        onHomeCityExpanded = cityListViewModel::onHomeCityExpanded,
        listContent = { activeCityId, onCityClick ->
            CityListScreen(
                onCityClick = onCityClick,
                onGraphicViewClick = { cityId ->
                    onCityClick(cityId)
                    directCityId = cityId
                    directDestination = Destinations.GRAPHIC_VIEW
                    directRequest += 1
                },
                onRadarClick = { cityId ->
                    onCityClick(cityId)
                    directCityId = cityId
                    directDestination = Destinations.RADAR
                    directRequest += 1
                },
                onSettingsClick = onSettingsClick,
                onHelpClick = onHelpClick,
                onCompareClick = onCompareClick,
                selectedCityId = activeCityId,
                selectionEnabled = true,
                viewModel = cityListViewModel
            )
        },
        detailContent = { cityId ->
            // Chaque localité possède ainsi une pile de navigation et un
            // CityDetailViewModel ne contenant que son cityId.
            key(cityId) {
                val pendingRequest = pendingDirectDetailRequest(
                    request = directRequest,
                    handledRequest = handledDirectRequest,
                    requestCityId = directCityId,
                    activeCityId = cityId
                )
                TabletDetailNavHost(
                    cityId = cityId,
                    directRequest = pendingRequest,
                    directDestination = directDestination.takeIf { pendingRequest != null },
                    onDirectRequestConsumed = { token ->
                        if (token > handledDirectRequest) handledDirectRequest = token
                    }
                )
            }
        },
        emptyDetailContent = { TabletDetailPlaceholder() },
        modifier = Modifier.fillMaxSize()
    )
}

/**
 * Contenu maître-détail sans dépendance Hilt, afin de tester le comportement
 * adaptatif avec des slots déterministes dans les tests instrumentés.
 */
@Composable
internal fun TabletMasterDetailContent(
    availableCityIds: List<String>,
    listContent: @Composable (String?, (String) -> Unit) -> Unit,
    detailContent: @Composable (String) -> Unit,
    emptyDetailContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    homeExpandedCityId: String? = null,
    onHomeCityExpanded: ((String) -> Unit)? = null
) {
    var selectedCityId by rememberSaveable { mutableStateOf<String?>(null) }
    var knownCityIds by rememberSaveable { mutableStateOf<List<String>>(arrayListOf()) }
    val activeCityId = if (onHomeCityExpanded != null) {
        homeExpandedCityId?.takeIf { it in availableCityIds } ?: availableCityIds.lastOrNull()
    } else {
        resolveExpandedCityId(selectedCityId, knownCityIds, availableCityIds)
    }

    // La dernière localité ajoutée prend le focus, comme sur téléphone.
    // La sélection manuelle reste stable pendant les rafraîchissements météo.
    LaunchedEffect(availableCityIds, onHomeCityExpanded) {
        if (onHomeCityExpanded == null) {
            selectedCityId = activeCityId
            knownCityIds = ArrayList(availableCityIds)
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val listPaneWidth = tabletListPaneWidth(maxWidth)

        Row(
            modifier = Modifier
                .fillMaxSize()
                .testTag(TAG_TABLET_LAYOUT)
        ) {
            Box(
                modifier = Modifier
                    .width(listPaneWidth)
                    .fillMaxHeight()
                    .testTag(TAG_TABLET_LIST_PANE)
            ) {
                listContent(activeCityId) { cityId ->
                    if (onHomeCityExpanded != null) onHomeCityExpanded(cityId)
                    else selectedCityId = cityId
                }
            }

            VerticalDivider(
                modifier = Modifier.fillMaxHeight(),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag(TAG_TABLET_DETAIL_PANE)
            ) {
                val cityId = activeCityId
                if (cityId == null) {
                    emptyDetailContent()
                } else {
                    detailContent(cityId)
                }
            }
        }
    }
}

@Composable
private fun TabletDetailNavHost(
    cityId: String,
    directRequest: Int? = null,
    directDestination: String? = null,
    onDirectRequestConsumed: (Int) -> Unit = {}
) {
    val navController = rememberNavController()

    LaunchedEffect(directRequest, directDestination) {
        val token = directRequest ?: return@LaunchedEffect
        val route = directDetailRoute(directDestination, cityId)
        if (route != null && navController.currentDestination?.route != directDestination) {
            navController.navigate(route)
        }
        // Une action directe depuis la carte Home est un événement one-shot.
        // La marquer consommée empêche sa réouverture si la même ville est
        // sélectionnée normalement plus tard ou après une recréation d'écran.
        onDirectRequestConsumed(token)
    }

    NavHost(
        navController = navController,
        startDestination = Destinations.cityDetail(cityId),
        modifier = Modifier.fillMaxSize()
    ) {
        detailDestinations(
            navController = navController,
            showDetailBackButton = false,
            initialCityId = cityId
        )
    }
}

internal fun directDetailRoute(destination: String?, cityId: String): String? = when (destination) {
    Destinations.GRAPHIC_VIEW -> Destinations.graphicView(cityId)
    Destinations.RADAR -> Destinations.radar(cityId)
    else -> null
}

internal fun pendingDirectDetailRequest(
    request: Int,
    handledRequest: Int,
    requestCityId: String?,
    activeCityId: String
): Int? = request.takeIf {
    requestCityId == activeCityId && request > handledRequest
}

@Composable
private fun TabletDetailPlaceholder() {
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag(TAG_TABLET_DETAIL_PLACEHOLDER),
        color = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LocationCity,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(18.dp)
                            .size(34.dp)
                    )
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    text = stringResource(R.string.tablet_detail_placeholder_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.tablet_detail_placeholder_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

private fun NavGraphBuilder.commonFullScreenDestinations(navController: NavHostController) {
    composable(Destinations.LOCALITY_COMPARE) {
        LocalityCompareScreen(onBack = { navController.popBackStack() })
    }

    composable(Destinations.HELP) {
        HowItWorksScreen(onBack = { navController.popBackStack() })
    }

    composable(Destinations.SETTINGS) {
        SettingsScreen(onBack = { navController.popBackStack() })
    }
}

private fun NavGraphBuilder.detailDestinations(
    navController: NavHostController,
    showDetailBackButton: Boolean,
    initialCityId: String? = null
) {
    val detailRoute = initialCityId
        ?.let(Destinations::cityDetail)
        ?: Destinations.CITY_DETAIL

    composable(
        route = detailRoute,
        arguments = listOf(navArgument(Destinations.CITY_DETAIL_ARG) {
            type = NavType.StringType
            initialCityId?.let { defaultValue = it }
        })
    ) { backStackEntry ->
        val cityId = backStackEntry.arguments?.getString(Destinations.CITY_DETAIL_ARG)
            ?: return@composable
        CityDetailScreen(
            onBack = { navController.popBackStack() },
            showBackButton = showDetailBackButton,
            onConfidenceClick = { isoDate ->
                navController.navigate(Destinations.confidence(cityId, isoDate))
            },
            onEngineComparisonClick = {
                navController.navigate(Destinations.engineComparison(cityId))
            },
            onGraphicViewClick = {
                navController.navigate(Destinations.graphicView(cityId))
            },
            onMeteogramClick = {
                navController.navigate(Destinations.meteogram(cityId))
            },
            onRadarClick = {
                navController.navigate(Destinations.radar(cityId))
            }
        )
    }

    composable(
        route = Destinations.ENGINE_COMPARISON,
        arguments = listOf(navArgument(Destinations.CITY_DETAIL_ARG) {
            type = NavType.StringType
        })
    ) {
        EngineComparisonScreen(onBack = { navController.popBackStack() })
    }

    composable(
        route = Destinations.RADAR,
        arguments = listOf(navArgument(Destinations.CITY_DETAIL_ARG) {
            type = NavType.StringType
        })
    ) {
        RadarScreen(onBack = { navController.popBackStack() })
    }

    composable(
        route = Destinations.GRAPHIC_VIEW,
        arguments = listOf(navArgument(Destinations.CITY_DETAIL_ARG) {
            type = NavType.StringType
        })
    ) {
        GraphicForecastScreen(onBack = { navController.popBackStack() })
    }

    composable(
        route = Destinations.METEOGRAM,
        arguments = listOf(navArgument(Destinations.CITY_DETAIL_ARG) {
            type = NavType.StringType
        })
    ) {
        MeteogramScreen(onBack = { navController.popBackStack() })
    }

    // « Pourquoi cette convergence ? » reste une page dédiée : son contenu
    // est long et la navigation locale la conserve dans le volet de détail.
    composable(
        route = Destinations.CONFIDENCE,
        arguments = listOf(
            navArgument(Destinations.CITY_DETAIL_ARG) { type = NavType.StringType },
            navArgument(Destinations.CONFIDENCE_DATE_ARG) { type = NavType.StringType }
        )
    ) {
        ConfidenceExplanationScreen(onBack = { navController.popBackStack() })
    }
}

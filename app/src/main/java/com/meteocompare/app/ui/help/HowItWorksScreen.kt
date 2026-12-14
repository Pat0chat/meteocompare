package com.meteocompare.app.ui.help

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SettingsSuggest
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbCloudy
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.unit.dp
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.ui.components.CollapsibleSectionHeader
import com.meteocompare.app.ui.components.WeatherIconDecorative
import com.meteocompare.app.ui.components.semanticTint
import com.meteocompare.app.ui.components.statusAccent
import com.meteocompare.app.ui.components.statusSymbol
import com.meteocompare.app.ui.components.statusLabelRes
import com.meteocompare.app.ui.components.statusDescriptionRes
import com.meteocompare.app.ui.theme.confidenceColor
import kotlinx.coroutines.launch

private data class HelpSection(
    val step: Int,
    val title: String,
    val body: String,
    val menuTitle: String,
    val menuIcon: ImageVector,
    val illustration: @Composable () -> Unit,
    val footer: (@Composable () -> Unit)? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HowItWorksScreen(onBack: () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.help_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.nav_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                )
            )
        }
    ) { padding ->
        HowItWorksContent(modifier = Modifier.padding(padding))
    }
}

@Composable
private fun HowItWorksContent(modifier: Modifier = Modifier) {
    // Visible order is also the navigation order: status explanations are 04.
    val sections = listOf(
        HelpSection(
            step = 1,
            title = stringResource(R.string.help_section_1_title),
            body = stringResource(R.string.help_section_1_body),
            menuTitle = stringResource(R.string.help_menu_models),
            menuIcon = Icons.Outlined.WbCloudy,
            illustration = { ModelSourcesIllustration() }
        ),
        HelpSection(
            step = 2,
            title = stringResource(R.string.help_section_2_title),
            body = stringResource(R.string.help_section_2_body),
            menuTitle = stringResource(R.string.help_menu_engines),
            menuIcon = Icons.Outlined.Layers,
            illustration = { EngineModesIllustration() },
            footer = { CalculationDetail(R.string.help_calc_engines_title, R.string.help_calc_engines_body) }
        ),
        HelpSection(
            step = 3,
            title = stringResource(R.string.help_section_3_title),
            body = stringResource(R.string.help_section_3_body),
            menuTitle = stringResource(R.string.help_menu_conditions),
            menuIcon = Icons.Outlined.WaterDrop,
            illustration = { HierarchicalConsensusIllustration() },
            footer = {
                Text(
                    text = stringResource(R.string.help_hierarchical_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start
                )
                CalculationDetail(R.string.help_calc_conditions_title, R.string.help_calc_conditions_body)
            }
        ),
        HelpSection(
            step = 4,
            title = stringResource(R.string.help_section_6_title),
            body = stringResource(R.string.help_section_6_body),
            menuTitle = stringResource(R.string.help_menu_statuses),
            menuIcon = Icons.Outlined.Info,
            illustration = { ConditionStatusesIllustration() },
            footer = { HelpFootnote(R.string.condition_legend_not_probability) }
        ),
        HelpSection(
            step = 5,
            title = stringResource(R.string.help_section_4_title),
            body = stringResource(R.string.help_section_4_body),
            menuTitle = stringResource(R.string.help_menu_agreement),
            menuIcon = Icons.Outlined.TrackChanges,
            illustration = { ConvergenceIllustration() },
            footer = {
                HelpFootnote(R.string.help_convergence_example_note)
                HelpFootnote(R.string.convergence_expand_hint)
                CalculationDetail(R.string.help_calc_scores_title, R.string.help_calc_scores_body, showScoreExample = true)
                CalculationDetail(R.string.help_calc_rain_title, R.string.help_calc_rain_body)
                CalculationDetail(R.string.help_calc_other_title, R.string.help_calc_other_body)
                CalculationDetail(R.string.help_calc_history_title, R.string.help_calc_history_body)
                CalculationDetail(R.string.help_calc_evolution_title, R.string.help_calc_evolution_body)
            }
        ),
        HelpSection(
            step = 6,
            title = stringResource(R.string.help_section_5_title),
            body = stringResource(R.string.help_section_5_body),
            menuTitle = stringResource(R.string.help_menu_sunshine),
            menuIcon = Icons.Outlined.WbSunny,
            illustration = { SunshineMethodIllustration() },
            footer = {
                HelpFootnote(R.string.help_sunshine_note)
                CalculationDetail(R.string.help_calc_sun_title, R.string.help_calc_sun_body)
            }
        )
    )

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item { HelpHero() }
        item(key = "help_navigation") {
            HelpNavigationMenu(sections = sections, onSelect = { index ->
                scope.launch { listState.animateScrollToItem(index + 2) }
            })
        }

        sections.forEach { section ->
            item(key = "help_${section.step}") {
                TimelineSection(section = section)
            }
        }

        item { TakeawaySurface() }
    }
}


/** All six destinations remain visible, unlike a horizontally clipped list of chips. */
@Composable
private fun HelpNavigationMenu(sections: List<HelpSection>, onSelect: (Int) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("help_contents_menu"),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.Layers, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.help_contents_menu_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface)
            }
            sections.chunked(2).forEachIndexed { rowIndex, pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEachIndexed { columnIndex, section ->
                        val index = rowIndex * 2 + columnIndex
                        HelpMenuItem(section, onClick = { onSelect(index) },
                            modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpMenuItem(section: HelpSection, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 78.dp).testTag("help_menu_${section.step}"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.60f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(section.menuIcon, contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
                    Text(section.step.toString().padStart(2, '0'),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold)
                }
                Text(section.menuTitle,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun HelpHero() {
    val shape = RoundedCornerShape(32.dp)
    val heroBrush = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f),
            MaterialTheme.colorScheme.surfaceContainerLowest,
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.18f)
        )
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(heroBrush)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                shape = shape
            )
            .padding(22.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.help_subtitle),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start
                )
            }
        }
    }
}

@Composable
private fun TimelineSection(section: HelpSection) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.78f),
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StepBadge(step = section.step)

                Text(
                    text = section.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Start
                )
            }

            Text(
                text = section.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Start
            )

            section.illustration()
            section.footer?.invoke()
        }
    }
}

@Composable
private fun StepBadge(step: Int) {
    Surface(
        modifier = Modifier.size(42.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.82f),
        tonalElevation = 0.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = step.toString().padStart(2, '0'),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}


@Composable
private fun ModelSourcesIllustration(
    compact: Boolean = false,
    containerColor: Color = MaterialTheme.colorScheme.surface
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(if (compact) 26.dp else 22.dp),
        color = containerColor,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(if (compact) 16.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ModelBadgeRow(listOf("AROME", "ICON", "ECMWF"))
            ModelBadgeRow(listOf("GFS", "UKMO", "ARPEGE"))

            ConsensusConnector(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 54.dp else 44.dp)
            )

            Surface(
                modifier = Modifier.align(Alignment.CenterHorizontally),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OfficialMeteoCompareLogo(size = 60.dp)
                    Text(
                        text = "MeteoCompare",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelBadgeRow(models: List<String>) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        models.forEach { model ->
            ModelBadge(text = model, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun ModelBadge(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        tonalElevation = 0.dp,
        shadowElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.WbCloudy,
                contentDescription = null,
                tint = modelAccent(text),
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun OfficialMeteoCompareLogo(
    size: Dp,
    modifier: Modifier = Modifier
) {
    Image(
        painter = painterResource(id = R.drawable.ic_splash_logo),
        contentDescription = null,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
    )
}

@Composable
private fun modelAccent(model: String): Color = when (model) {
    "GFS" -> MaterialTheme.colorScheme.secondary
    "ECMWF" -> MaterialTheme.colorScheme.primary
    "ICON" -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
}

@Composable
private fun ConsensusConnector(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height)
        val starts = listOf(0.08f, 0.24f, 0.40f, 0.60f, 0.76f, 0.92f)

        starts.forEachIndexed { index, xFraction ->
            val start = Offset(size.width * xFraction, 0f)
            val path = Path().apply {
                moveTo(start.x, start.y)
                cubicTo(
                    start.x,
                    size.height * 0.52f,
                    center.x + (index - 2.5f) * 10f,
                    size.height * 0.62f,
                    center.x,
                    center.y
                )
            }
            drawPath(path = path, color = color, style = Stroke(width = 2.dp.toPx()))
        }

        drawCircle(
            color = color,
            radius = 3.dp.toPx(),
            center = center
        )
    }
}

private data class EngineItem(
    val title: String,
    val body: String,
    val icon: ImageVector,
    val container: Color,
    val accent: Color
)

@Composable
private fun EngineModesIllustration() {
    val items = listOf(
        EngineItem(
            title = stringResource(R.string.help_engine_multi_title),
            body = stringResource(R.string.help_engine_multi_body),
            icon = Icons.Outlined.Layers,
            container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f),
            accent = MaterialTheme.colorScheme.primary
        ),
        EngineItem(
            title = stringResource(R.string.help_engine_calibration_title),
            body = stringResource(R.string.help_engine_calibration_body),
            icon = Icons.Outlined.SettingsSuggest,
            container = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.52f),
            accent = MaterialTheme.colorScheme.tertiary
        ),
        EngineItem(
            title = stringResource(R.string.help_engine_scenarios_title),
            body = stringResource(R.string.help_engine_scenarios_body),
            icon = Icons.Outlined.TrackChanges,
            container = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.56f),
            accent = MaterialTheme.colorScheme.secondary
        ),
        EngineItem(
            title = stringResource(R.string.help_engine_adaptive_title),
            body = stringResource(R.string.help_engine_adaptive_body),
            icon = Icons.Outlined.Air,
            container = MaterialTheme.colorScheme.surfaceContainerHigh,
            accent = MaterialTheme.colorScheme.primary
        )
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowItems.forEach { item ->
                    EngineTile(item = item, modifier = Modifier.weight(1f))
                }
                if (rowItems.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.help_engines_compute_variables),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start
                )
                VariableIconRow()
            }
        }
    }
}

@Composable
private fun EngineTile(item: EngineItem, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.heightIn(min = 180.dp),
        shape = RoundedCornerShape(20.dp),
        color = item.container,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Surface(
                modifier = Modifier.size(36.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.74f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = item.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Start
            )
            Text(
                text = item.body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Start
            )
        }
    }
}

@Composable
internal fun HierarchicalConsensusIllustration() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ConditionWorkflowIllustration()
        Surface(
            modifier = Modifier.align(Alignment.CenterHorizontally),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            )
        ) {
            Text(
                text = stringResource(R.string.help_section_3_title),
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold
            )
        }

        ConsensusBranchConnector(
            modifier = Modifier.fillMaxWidth().height(30.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ConsensusScenario(
                modifier = Modifier.weight(1f),
                title = stringResource(R.string.help_hierarchical_dry),
                tag = "help_condition_dry",
                percentage = 72,
                accent = MaterialTheme.colorScheme.secondary,
                container = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.46f),
                conditions = listOf(
                    WeatherCondition.CLEAR,
                    WeatherCondition.PARTLY_CLOUDY,
                    WeatherCondition.OVERCAST,
                    WeatherCondition.FOG
                ),
                body = stringResource(R.string.help_hierarchical_dry_body)
            )

            ConsensusScenario(
                modifier = Modifier.weight(1f),
                title = stringResource(R.string.help_hierarchical_precip),
                tag = "help_condition_precip",
                percentage = 28,
                accent = MaterialTheme.colorScheme.primary,
                container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
                conditions = listOf(
                    WeatherCondition.DRIZZLE,
                    WeatherCondition.RAIN,
                    WeatherCondition.SNOW,
                    WeatherCondition.THUNDERSTORM
                ),
                body = stringResource(R.string.help_hierarchical_precip_body)
            )
        }
    }
}

@Composable
private fun ConsensusBranchConnector(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f)
    Canvas(modifier = modifier) {
        val top = Offset(size.width / 2f, 0f)
        val left = Offset(size.width * 0.25f, size.height)
        val right = Offset(size.width * 0.75f, size.height)
        val midY = size.height * 0.48f

        drawLine(color, top, Offset(top.x, midY), strokeWidth = 2.dp.toPx())
        drawLine(color, Offset(left.x, midY), Offset(right.x, midY), strokeWidth = 2.dp.toPx())
        drawLine(color, Offset(left.x, midY), left, strokeWidth = 2.dp.toPx())
        drawLine(color, Offset(right.x, midY), right, strokeWidth = 2.dp.toPx())
        drawCircle(color = color, radius = 2.5.dp.toPx(), center = left)
        drawCircle(color = color, radius = 2.5.dp.toPx(), center = right)
    }
}

@Composable
private fun ConsensusScenario(
    title: String,
    tag: String,
    percentage: Int,
    accent: Color,
    container: Color,
    conditions: List<WeatherCondition>,
    body: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxHeight().heightIn(min = 180.dp).testTag(tag),
        shape = RoundedCornerShape(20.dp),
        color = container,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = "$percentage %",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            WeatherConditionRow(conditions)
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ConvergenceIllustration() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ConfidencePanel(
            title = stringResource(R.string.help_convergence_strong_title),
            body = stringResource(R.string.help_convergence_strong_body),
            percentage = 86,
            accent = confidenceColor(86),
            container = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.40f),
            positive = true
        )
        ConfidencePanel(
            title = stringResource(R.string.help_convergence_uncertain_title),
            body = stringResource(R.string.help_convergence_uncertain_body),
            percentage = 43,
            accent = confidenceColor(43),
            container = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.34f),
            positive = false
        )
    }
}

@Composable
private fun ConfidencePanel(
    title: String,
    body: String,
    percentage: Int,
    accent: Color,
    container: Color,
    positive: Boolean
) {
    var targetProgress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(percentage) {
        targetProgress = (percentage / 100f).coerceIn(0f, 1f)
    }
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 650),
        label = "helpConfidence"
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = container,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier.size(38.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.76f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (positive) {
                            Icon(
                                imageVector = Icons.Outlined.TrackChanges,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(21.dp)
                            )
                        } else {
                            Text(
                                text = "?",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = accent
                            )
                        }
                    }
                }

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "$percentage %",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }

            ProgressTrack(progress = animatedProgress, accent = accent)

            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Start
            )
        }
    }
}

@Composable
private fun ProgressTrack(progress: Float, accent: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(9.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(9.dp)
                .clip(CircleShape)
                .background(accent)
        )
    }
}

@Composable
private fun VariableIconRow() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        VariableChip(Icons.Outlined.Thermostat, Modifier.weight(1f))
        VariableChip(Icons.Outlined.WaterDrop, Modifier.weight(1f))
        VariableChip(Icons.Outlined.Air, Modifier.weight(1f))
        VariableChip(Icons.Outlined.WbCloudy, Modifier.weight(1f))
    }
}

@Composable
private fun VariableChip(icon: ImageVector, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun WeatherConditionRow(conditions: List<WeatherCondition>) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        conditions.forEach { condition ->
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center
            ) {
                WeatherIconDecorative(
                    condition = condition,
                    size = 28.dp,
                    tint = condition.semanticTint()
                )
            }
        }
    }
}

@Composable
private fun TakeawaySurface() {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.32f)
                    )
                )
            )
            .padding(18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(46.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    OfficialMeteoCompareLogo(size = 60.dp)
                }
            }

            Text(
                text = stringResource(R.string.help_footer_note),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Start
            )
        }
    }
}


/** These diagrams explain the production engine; their percentages are illustrative only. */
/** Optional second reading level: worked examples and calculation rules. */
@Composable
private fun CalculationDetail(titleRes: Int, bodyRes: Int, showScoreExample: Boolean = false) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(Modifier.fillMaxWidth()) {
            CollapsibleSectionHeader(text = stringResource(titleRes), expanded = expanded,
                onToggle = { expanded = !expanded }, titleMaxLines = 3,
                modifier = Modifier.testTag("help_calculation_${titleRes}_toggle"))
            if (expanded) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(bodyRes), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (showScoreExample) {
                        val tone = confidenceColor(60)
                        Text("60 %", style = MaterialTheme.typography.titleLarge,
                            color = tone, fontWeight = FontWeight.Bold)
                        ProgressTrack(0.6f, tone)
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpFootnote(textRes: Int) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Start
    )
}

@Composable
private fun ConditionWorkflowIllustration() {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier.fillMaxWidth().testTag("help_condition_workflow")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            listOf(
                R.string.help_condition_step_native,
                R.string.help_condition_step_derived,
                R.string.help_condition_step_consensus
            ).forEachIndexed { index, textRes ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                        Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Text(
                        text = stringResource(textRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
internal fun SunshineMethodIllustration() {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("help_sunshine_method"),
        shape = RoundedCornerShape(20.dp),
        color = scheme.surfaceContainerLowest
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(shape = CircleShape, color = scheme.tertiaryContainer) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.WbSunny, null,
                            tint = scheme.onTertiaryContainer, modifier = Modifier.size(27.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.help_sunshine_window_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.help_sunshine_window_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant)
                }
            }
            HelpSeparator()
            HelpEvidenceRow("01", R.string.help_sunshine_source_title,
                R.string.help_sunshine_source_body)
            HelpSeparator()
            HelpEvidenceRow("02", R.string.help_sunshine_irradiance_title,
                R.string.help_sunshine_irradiance_body)
            HelpSeparator()
            HelpEvidenceRow("03", R.string.help_sunshine_clouds_title,
                R.string.help_sunshine_clouds_body)
        }
    }
}

@Composable
private fun HelpEvidenceRow(number: String, titleRes: Int, bodyRes: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(number, style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(25.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold)
            Text(stringResource(bodyRes), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HelpSeparator() {
    Spacer(Modifier.fillMaxWidth().height(1.dp)
        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)))
}

/** Technical diagnostic vocabulary; ordinary forecast icons omit the estimation marker. */
@Composable
internal fun ConditionStatusesIllustration() {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("help_condition_statuses"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            Text(stringResource(R.string.help_status_diagnostics),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp))
            ConditionStatus.entries.forEachIndexed { index, status ->
                if (index != 0) HelpSeparator()
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .testTag("help_status_${status.name}")
                        .padding(vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(shape = CircleShape,
                        color = statusAccent(status).copy(alpha = 0.12f)) {
                        Box(Modifier.size(43.dp), contentAlignment = Alignment.Center) {
                            if (status == ConditionStatus.RELIABLE || status == ConditionStatus.ESTIMATED) {
                                WeatherIconDecorative(WeatherCondition.PARTLY_CLOUDY, size = 27.dp)
                            } else {
                                Text(statusSymbol(status),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = statusAccent(status))
                            }
                        }
                    }
                    Column(modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(stringResource(statusLabelRes(status)),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold)
                        Text(stringResource(statusDescriptionRes(status)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            HelpSeparator()
            listOf("↗" to R.string.solar_slot_sunrise, "↘" to R.string.solar_slot_sunset,
                "↕" to R.string.solar_slot_both).forEach { (symbol, label) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(symbol, Modifier.width(43.dp), textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

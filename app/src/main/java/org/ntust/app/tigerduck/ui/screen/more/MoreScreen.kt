package org.ntust.app.tigerduck.ui.screen.more

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.FeatureCategory
import org.ntust.app.tigerduck.ui.component.ComingSoonDialog
import org.ntust.app.tigerduck.ui.component.PageHeaderPosition
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.SectionHeader
import org.ntust.app.tigerduck.ui.navigation.Screen
import org.ntust.app.tigerduck.ui.navigation.icon
import org.ntust.app.tigerduck.ui.navigation.toRoute
import org.ntust.app.tigerduck.ui.screen.evaluation.EvaluationDotted

/**
 * The cards that open a page rather than "Coming soon". Derived from
 * [AppFeature.isImplemented], the one place that decides, so shipping a
 * feature is one edit and More cannot disagree with the tab bar.
 */
internal val implementedFeatures: Set<AppFeature> =
    AppFeature.entries.filter { it.isImplemented }.toSet()

/** The More page's first section: the pages a tab can show too. */
private val pageFeatures =
    listOf(AppFeature.HOME, AppFeature.CLASS_TABLE, AppFeature.CALENDAR, AppFeature.SCHOOL_MAIL)

/** The More page's sections after the pages: every other shipped feature, by category. */
internal fun moreCategorySections(): List<Pair<FeatureCategory?, List<AppFeature>>> =
    AppFeature.moreFeatures
        .filter { feature -> feature !in pageFeatures }
        .groupBy { it.category }
        .toList()
        .sortedBy { (cat, _) -> cat?.ordinal ?: 99 }

/** [evaluationDot]: a course evaluation is left to fill, which its card's red dot says. */
@Composable
fun MoreScreen(navController: NavController, evaluationDot: Boolean = false) {
    var showNotImplemented by remember { mutableStateOf(false) }

    val grouped = moreCategorySections()
    val dotted = if (evaluationDot) setOf(AppFeature.COURSE_EVALUATION) else emptySet()

    PageScaffold(
        title = stringResource(R.string.feature_more),
        headerPosition = PageHeaderPosition.InContent,
        actions = {
            IconButton(onClick = { navController.navigate(Screen.Settings.route) }) {
                Icon(
                    Icons.Filled.Settings, stringResource(R.string.feature_settings),
                    modifier = Modifier.size(28.dp)
                )
            }
        },
    ) { padding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(padding)) {
            val columns = featureGridColumns(maxWidth)
            val cardSize = rememberFeatureCardSize(
                labels = (pageFeatures + grouped.flatMap { it.second }).map { stringResource(it.displayNameRes) },
                gridWidthPx = constraints.maxWidth,
                columns = columns,
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp)
            ) {
                item { Header() }

                // Pages section (first section)
                item { SectionHeader(title = stringResource(R.string.more_section_pages)) }
                item {
                    FeatureGrid(
                        features = pageFeatures,
                        columns = columns,
                        cardSize = cardSize,
                        implementedFeatures = implementedFeatures,
                        navController = navController,
                        onNotImplemented = { showNotImplemented = true },
                        dotted = dotted,
                    )
                }

                grouped.forEachIndexed { index, (category, features) ->
                    item {
                        SectionHeader(
                            title = category?.let { stringResource(it.displayNameRes) }
                                ?: stringResource(R.string.more_section_other),
                            modifier = Modifier.padding(top = 16.dp)
                        )
                    }
                    item {
                        FeatureGrid(
                            features = features,
                            columns = columns,
                            cardSize = cardSize,
                            implementedFeatures = implementedFeatures,
                            navController = navController,
                            onNotImplemented = { showNotImplemented = true },
                            dotted = dotted,
                        )
                    }
                }
            }
        }
    }

    if (showNotImplemented) {
        ComingSoonDialog(onDismiss = { showNotImplemented = false })
    }
}

@Composable
internal fun FeatureGrid(
    features: List<AppFeature>,
    columns: Int,
    cardSize: FeatureCardSize,
    implementedFeatures: Set<AppFeature>,
    navController: NavController,
    onNotImplemented: () -> Unit,
    /** The features whose card carries the red dot of something left to do. */
    dotted: Set<AppFeature> = emptySet(),
) {
    val rows = features.chunked(columns)
    Column(
        modifier = Modifier.padding(horizontal = FeatureGridPadding),
        verticalArrangement = Arrangement.spacedBy(FeatureCardSpacing)
    ) {
        rows.forEach { rowFeatures ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(FeatureCardSpacing),
                modifier = Modifier.fillMaxWidth()
            ) {
                rowFeatures.forEach { feature ->
                    val interactionSource = remember { MutableInteractionSource() }
                    val isPressed by interactionSource.collectIsPressedAsState()
                    val scale by animateFloatAsState(
                        targetValue = if (isPressed) 0.92f else 1f,
                        label = "cardScale"
                    )
                    Card(
                        onClick = {
                            if (feature in implementedFeatures) {
                                // Tapping the same tile twice would otherwise stack two
                                // copies of the destination on the back stack.
                                navController.navigate(feature.toRoute()) {
                                    launchSingleTop = true
                                }
                            } else {
                                onNotImplemented()
                            }
                        },
                        interactionSource = interactionSource,
                        modifier = Modifier
                            .weight(1f)
                            .height(cardSize.height)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    ) {
                        FeatureCardContent(feature, cardSize, dotted = feature in dotted)
                    }
                }
                repeat(columns - rowFeatures.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** A card's icon, with the red dot of something left to do while [dotted], over its name. */
@Composable
private fun FeatureCardContent(feature: AppFeature, cardSize: FeatureCardSize, dotted: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(FeatureCardPadding),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        EvaluationDotted(shows = dotted) {
            Icon(
                imageVector = feature.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(FeatureIconSize)
            )
        }
        val label = stringResource(feature.displayNameRes)
        Text(
            text = label,
            modifier = Modifier.width(cardSize.labelWidth),
            style = cardSize.labelStyle(label, featureLabelStyle()),
            maxLines = FeatureLabelMaxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

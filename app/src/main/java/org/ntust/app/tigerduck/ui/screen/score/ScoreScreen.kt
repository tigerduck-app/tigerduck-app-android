// The 成績 tab: student header, credit summary, and the semester list it
// assembles from the sibling files.

package org.ntust.app.tigerduck.ui.screen.score

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.CreditSummary
import org.ntust.app.tigerduck.data.model.GpaTrendPoint
import org.ntust.app.tigerduck.network.NtustScoreService
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.PageHeaderPosition
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.SyncStatusDot
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh
import org.ntust.app.tigerduck.ui.component.pageWebMenu
import org.ntust.app.tigerduck.ui.screen.signin.AutoSignInFailedBanner
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.util.formatCredits

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScoreScreen(
    viewModel: ScoreViewModel = hiltViewModel(),
    onOpenSignInSettings: () -> Unit = {},
    // A slot because its view model comes from Hilt, which a test of this page doesn't have.
    signInBanner: @Composable () -> Unit = { AutoSignInFailedBanner() },
    /** Opens a page on the school's site: the ⋮'s Open in Browser, for the transcript's. */
    onOpenWebPage: (String) -> Unit = {},
) {
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val syncedAtMs by viewModel.syncedAtMs.collectAsStateWithLifecycle()
    val opensWebPage by viewModel.opensWebPage.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.load() }

    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    // Keyed on the view model, as Home's is, so a remount collects afresh.
    LaunchedEffect(viewModel) {
        viewModel.noNetworkEvent.collect {
            snackbarHostState.showSnackbar(resources.getString(R.string.error_network_unavailable))
        }
    }

    var selectedCourse by remember { mutableStateOf<CourseGrade?>(null) }

    PageScaffold(
        title = stringResource(R.string.feature_score),
        headerPosition = PageHeaderPosition.InContent,
        syncDot = {
            SyncStatusDot(
                servers = ServerKind.transcriptSources,
                isLoading = isRefreshing,
                syncedAtMs = syncedAtMs,
            )
        },
        // Signed out too, as on the iPhone: the school's site has its own sign-in.
        menu = if (opensWebPage) pageWebMenu { onOpenWebPage(NtustScoreService.SCORE_ROOT_URL) } else null,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        TigerPullToRefresh(
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.triggerRefresh() },
            modifier = Modifier.fillMaxSize().padding(padding),
            refreshingMessage = stringResource(R.string.refreshing_message),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Header()
                signInBanner()

                ScoreBody(
                    viewModel = viewModel,
                    isRefreshing = isRefreshing,
                    onOpenSignInSettings = onOpenSignInSettings,
                    onCourseTap = { selectedCourse = it },
                )
            }
        }
    }

    selectedCourse?.let { course ->
        CourseDetailDialog(
            course = course,
            lookupRoster = viewModel::rosterCourse,
            onDismiss = { selectedCourse = null },
        )
    }
}

/** The page below its header: the sign-in or empty state, or the report. */
@Composable
private fun ScoreBody(
    viewModel: ScoreViewModel,
    isRefreshing: Boolean,
    onOpenSignInSettings: () -> Unit,
    onCourseTap: (CourseGrade) -> Unit,
) {
    val report by viewModel.report.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val rankingScope by viewModel.rankingScope.collectAsStateWithLifecycle()
    val collapsedTerms by viewModel.collapsedTerms.collectAsStateWithLifecycle()

    // Published rankings plus a computed point for any term the school has
    // not posted yet. Derived here rather than in the view model so it is
    // rebuilt when the report changes and not on every scroll frame.
    val gpaTrend = remember(report) { GpaTrendPoint.trendFor(report) }
    val gpaByTerm = remember(gpaTrend) { gpaTrend.associateBy { it.term } }

    when {
        !isLoggedIn -> EmptyStateView(
            icon = Icons.Filled.Lock,
            title = stringResource(R.string.common_not_signed_in),
            message = stringResource(R.string.score_not_signed_in_message),
            modifier = Modifier.padding(top = 32.dp),
            actionLabel = stringResource(R.string.onboarding_sign_in_button),
            onAction = onOpenSignInSettings,
        )

        !viewModel.hasContent && !isRefreshing -> EmptyStateView(
            icon = Icons.Filled.Search,
            title = stringResource(R.string.score_empty_title),
            message = errorMessage ?: stringResource(R.string.score_empty_message),
            modifier = Modifier.padding(top = 32.dp)
        )

        else -> {
            StudentHeaderCard(
                student = report.student,
                currentTerm = report.currentTerm,
            )
            Spacer(Modifier.height(8.dp))
            CreditSummaryCard(summary = remember(report) { report.currentCredits })
            // Not `rankings.isNotEmpty()`: a first-term student
            // has no published ranking at all, and the estimate
            // is exactly what they came here to see.
            if (gpaTrend.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                RankingsTrendCard(
                    points = gpaTrend,
                    scope = rankingScope,
                    onScopeChange = viewModel::setRankingScope,
                )
            }
            Spacer(Modifier.height(4.dp))
            viewModel.groupedCourses.forEach { (term, courses) ->
                SemesterSection(
                    term = term,
                    courses = courses,
                    gpaPoint = gpaByTerm[term],
                    isCollapsed = term in collapsedTerms,
                    onToggle = { viewModel.toggleCollapse(term) },
                    onCourseTap = onCourseTap
                )
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

// --- Student header ---
@Composable
private fun StudentHeaderCard(student: String, currentTerm: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.School,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = student.ifEmpty { stringResource(R.string.feature_score) },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                if (currentTerm.isNotEmpty()) {
                    Text(
                        text = formatCurrentTerm(
                            stringResource(R.string.score_term_format),
                            currentTerm
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
                    )
                }
            }
        }
    }
}
/** A four-character term code as its year digits and its last character; null for any other length. */
internal fun termYearAndPart(code: String): Pair<String, Char>? =
    if (code.length != 4) null else code.take(3) to code.last()

internal fun formatCurrentTerm(pattern: String, code: String): String {
    val (year, part) = termYearAndPart(code) ?: return code
    return pattern.format(year, part.toString())
}

// --- Credit summary ---
@Composable
internal fun CreditSummaryCard(summary: CreditSummary) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                text = stringResource(R.string.score_credit_summary_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CreditStat(
                    stringResource(R.string.score_credit_earned),
                    summary.earned.total,
                    Modifier.weight(1f)
                )
                CreditStat(
                    stringResource(R.string.score_credit_enrolled),
                    summary.enrolled.total,
                    Modifier.weight(1f)
                )
                CreditStat(
                    stringResource(R.string.score_credit_total),
                    summary.total.total,
                    Modifier.weight(1f)
                )
            }
        }
    }
}
@Composable
private fun CreditStat(label: String, value: Float, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .padding(vertical = 8.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value.formatCredits(),
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)
        )
    }
}

// --- GPA trend ---
@Composable
internal fun displayTerm(code: String): String {
    val (year, part) = termYearAndPart(code) ?: return code
    val label = when (part) {
        '1' -> stringResource(R.string.score_semester_upper)
        '2' -> stringResource(R.string.score_semester_lower)
        else -> part.toString()
    }
    return stringResource(R.string.score_academic_year_semester, year, label)
}

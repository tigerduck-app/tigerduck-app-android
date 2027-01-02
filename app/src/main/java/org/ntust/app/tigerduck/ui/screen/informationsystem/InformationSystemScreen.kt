package org.ntust.app.tigerduck.ui.screen.informationsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.model.PortalCategory
import org.ntust.app.tigerduck.network.model.PortalLink
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh
import org.ntust.app.tigerduck.ui.component.pageWebMenu
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

@Composable
fun InformationSystemScreen(
    onOpenLink: (title: String, url: String) -> Unit,
    onOpenSignInSettings: () -> Unit = {},
    viewModel: InformationSystemViewModel = hiltViewModel(),
) {
    // Only zh vs. en variants exist on NTUST's own portal — every other app
    // locale falls back to English.
    val useEnglish = LocalConfiguration.current.locales[0].language != "zh"
    LaunchedEffect(useEnglish) { viewModel.load(useEnglish) }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val opensWebPage by viewModel.opensWebPage.collectAsStateWithLifecycle()

    InformationSystemContent(
        state = state,
        isLoggedIn = isLoggedIn,
        onRefresh = { viewModel.refresh(useEnglish) },
        onSearchChange = viewModel::setSearch,
        onCategorySelect = viewModel::setCategory,
        onOpenLink = onOpenLink,
        onOpenSignInSettings = onOpenSignInSettings,
        // Signed in only, as on the iPhone, which offers it for the list it reads.
        webPage = portalPage(useEnglish).takeIf { isLoggedIn && opensWebPage },
    )
}

@Composable
internal fun InformationSystemContent(
    state: InformationSystemViewModel.State,
    isLoggedIn: Boolean,
    onRefresh: () -> Unit,
    onSearchChange: (String) -> Unit,
    onCategorySelect: (PortalCategory?) -> Unit,
    onOpenLink: (title: String, url: String) -> Unit,
    onOpenSignInSettings: () -> Unit,
    /** The portal page the ⋮'s Open in Browser opens through [onOpenLink]; null for no ⋮. */
    webPage: String? = null,
) {
    val isLoading = state.loadState is InformationSystemViewModel.LoadState.Loading
    val title = stringResource(R.string.feature_information_system)

    PageScaffold(title = title, menu = webPage?.let { url -> pageWebMenu { onOpenLink(title, url) } }) { padding ->
        TigerPullToRefresh(
            isRefreshing = isLoading,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            refreshingMessage = stringResource(R.string.refreshing_message),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                when {
                    !isLoggedIn -> EmptyStateView(
                        icon = Icons.Filled.Lock,
                        title = stringResource(R.string.common_not_signed_in),
                        message = stringResource(R.string.common_sign_in_required_feature),
                        modifier = Modifier.padding(top = 32.dp),
                        actionLabel = stringResource(R.string.onboarding_sign_in_button),
                        onAction = onOpenSignInSettings,
                    )

                    state.items.isEmpty() && state.loadState is InformationSystemViewModel.LoadState.Failed -> {
                        val message = state.loadState.message
                        EmptyStateView(
                            icon = Icons.Filled.Public,
                            title = stringResource(R.string.information_system_load_failed),
                            message = message,
                            modifier = Modifier.pullable(),
                        )
                    }

                    else -> {
                        SearchField(value = state.searchText, onValueChange = onSearchChange)
                        CategoryChipRow(
                            selected = state.selectedCategory,
                            onSelect = onCategorySelect,
                        )
                        if (state.displayed.isEmpty() && !isLoading) {
                            EmptyStateView(
                                icon = Icons.Filled.Search,
                                title = stringResource(R.string.information_system_search_empty),
                                message = null,
                                modifier = Modifier.pullable(),
                            )
                        } else {
                            // The TigerDuck browser signs each school site in itself (SchoolBrowserSignIn).
                            PortalLinkList(links = state.displayed, groupByCategory = state.selectedCategory == null, onOpen = { link ->
                                onOpenLink(link.name, link.address)
                            })
                        }
                    }
                }
            }
        }
    }
}

/** Scrollable with nothing to scroll, so the pull that retries still reaches [TigerPullToRefresh]. */
@Composable
private fun Modifier.pullable(): Modifier =
    fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 32.dp)

@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit) {
    TigerDuckTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        placeholder = { Text(stringResource(R.string.action_search)) },
        singleLine = true,
        shape = FieldShape,
    )
}

@Composable
private fun CategoryChipRow(
    selected: PortalCategory?,
    onSelect: (PortalCategory?) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.information_system_all_services)) },
            )
        }
        items(PortalCategory.entries) { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onSelect(if (selected == category) null else category) },
                label = { Text(stringResource(category.displayNameRes)) },
            )
        }
    }
}

@Composable
private fun PortalLinkList(
    links: List<PortalLink>,
    groupByCategory: Boolean,
    onOpen: (PortalLink) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (groupByCategory) {
            val grouped = links.groupBy { it.category }
            PortalCategory.entries.forEach { category ->
                val items = grouped[category] ?: return@forEach
                item(key = "header-${category.serviceId}") {
                    Text(
                        text = stringResource(category.displayNameRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                    )
                }
                itemsIndexed(items, key = { index, link -> "${category.serviceId}-$index-${link.url}" }) { _, link ->
                    PortalLinkRow(link = link, onClick = { onOpen(link) })
                }
            }
        } else {
            // NTUST's own portal page repeats the same URL under more than one link
            // (e.g. two menu entries both pointing at courseselection.ntust.edu.tw/),
            // so (category, url) alone is not a unique key — the index is what makes
            // it one, same as the grouped branch above.
            itemsIndexed(links, key = { index, link -> "${link.category.serviceId}-$index-${link.url}" }) { _, link ->
                PortalLinkRow(link = link, onClick = { onOpen(link) })
            }
        }
    }
}

/** The arrow a service that opens carries at its end. */
internal const val PORTAL_LINK_ARROW_TAG = "portal_link_arrow"

/**
 * A service that does not open ([opens]) reads as disabled, as on the iPhone (tigerduck-app#1181):
 * its name at half the secondary text's strength, no arrow, and no tap. One that answers only on
 * the school's network ([isCampusOnly]) has a graduation cap, which TalkBack says after its name.
 */
@Composable
private fun PortalLinkRow(link: PortalLink, onClick: () -> Unit) {
    val opens = link.opens
    val onSurface = MaterialTheme.colorScheme.onSurface
    val campusOnly = if (link.isCampusOnly) stringResource(R.string.information_system_campus_network_only) else null
    Surface(
        onClick = onClick,
        enabled = opens,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        // The row's state, not the cap's description, which TalkBack would read in place of the name.
        modifier = Modifier.fillMaxWidth().semantics { if (campusOnly != null) stateDescription = campusOnly },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = link.name,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (opens) onSurface else onSurface.copy(alpha = ContentAlpha.SECONDARY / 2),
                modifier = Modifier.weight(1f),
            )
            if (campusOnly != null) {
                Icon(
                    Icons.Outlined.School,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (opens) {
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(start = 8.dp).testTag(PORTAL_LINK_ARROW_TAG),
                )
            }
        }
    }
}

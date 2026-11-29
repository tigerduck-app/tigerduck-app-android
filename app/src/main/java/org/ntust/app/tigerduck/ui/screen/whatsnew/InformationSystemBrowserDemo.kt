package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.R

// The Information System demo's browser: TigerDuck's own, as the Information System opens a
// service in it, and its address sheet, which says the site has signed the browser in.

/**
 * TigerDuck's browser on [link]: the top bar with Close and the host, the progress line through
 * [loading] (0 to 1), the page once loaded and the bottom bar; over them, as [sheet] brings it up,
 * the address sheet, its Signed in row lit by [signedIn].
 */
@Composable
internal fun InfoSystemDemoBrowser(
    link: InfoSystemDemoLink,
    modifier: Modifier,
    loading: () -> Float,
    sheet: () -> Float,
    signedIn: () -> Float,
) {
    val colors = MaterialTheme.colorScheme
    val loaded = { span(loading(), 0.7f, 1f) }
    Box(modifier.fillMaxSize().background(colors.surface)) {
        Column(Modifier.fillMaxSize()) {
            TopBar(link.url.toHttpUrlOrNull()?.host.orEmpty(), titleShown = loaded)
            ProgressLine(loading)
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                SignedInPage(Modifier.graphicsLayer { alpha = loaded() })
            }
            HorizontalDivider(color = colors.outlineVariant)
            BottomBar()
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = sheet() }.background(colors.scrim.copy(alpha = 0.32f)))
        AddressSheet(
            link.url,
            Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1f - sheet()) * size.height },
            signedIn,
        )
    }
}

/** Close, then the lock and the host, the page's title under it once [titleShown]. */
@Composable
private fun TopBar(host: String, titleShown: () -> Float) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Close, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).tapTarget("address"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(9.dp))
                Spacer(Modifier.width(3.dp))
                MockText(host, size = 10.sp)
            }
            Box(Modifier.graphicsLayer { alpha = titleShown() }) { TextLine(0.5f, height = 4.dp) }
        }
    }
}

/** The thin line under the bar: the load's progress while [loading] is under 1, a divider after. */
@Composable
private fun ProgressLine(loading: () -> Float) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().height(2.dp).drawBehind {
            val progress = loading()
            if (progress < 1f) {
                drawRect(colors.surfaceContainerHighest)
                drawRect(colors.primary, size = Size(size.width * progress, size.height))
            } else {
                drawRect(colors.outlineVariant, size = Size(size.width, 1.dp.toPx()))
            }
        },
    )
}

/** The grades page, signed in: the site's own bar with the student's name, and a term's grades. No sign-in form. */
@Composable
private fun SignedInPage(modifier: Modifier) {
    Column(modifier.fillMaxSize().background(Color.White)) {
        Row(
            Modifier.fillMaxWidth().height(22.dp).background(SiteBlue).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) { TextLine(0.55f, height = 5.dp, color = Color.White.copy(alpha = 0.85f)) }
            Icon(Icons.Filled.Person, contentDescription = null, tint = Color.White, modifier = Modifier.size(10.dp))
            Spacer(Modifier.width(3.dp))
            Box(Modifier.width(28.dp)) { TextLine(1f, height = 4.dp, color = Color.White.copy(alpha = 0.7f)) }
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextLine(0.4f, height = 7.dp, color = PageInk.copy(alpha = 0.55f))
            listOf(0.7f to "A+", 0.55f to "A", 0.8f to "A-", 0.5f to "B+", 0.65f to "A").forEach { (width, grade) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TextLine(width, color = PageInk.copy(alpha = 0.22f)) }
                    MockText(grade, size = 9.sp, weight = FontWeight.SemiBold, color = PageInk)
                }
            }
        }
    }
}

// The site's own colors, whatever the app's theme: a web page keeps its look.
private val SiteBlue = Color(0xFF1F4E8C)
private val PageInk = Color(0xFF1B1B1F)

/** Back, Forward, Reload, Find and ⋮; nothing to go back to yet. */
@Composable
private fun BottomBar() {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().height(26.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        listOf(
            Icons.AutoMirrored.Filled.ArrowBack to 0.38f,
            Icons.AutoMirrored.Filled.ArrowForward to 0.38f,
            Icons.Filled.Refresh to 1f,
            Icons.Filled.Search to 1f,
            Icons.Filled.MoreVert to 1f,
        ).forEach { (icon, alpha) -> Icon(icon, contentDescription = null, tint = ink.copy(alpha = alpha), modifier = Modifier.size(13.dp)) }
    }
}

/**
 * The address sheet, as a tap on the address opens it: the whole address, Copy, Share and
 * Browser, then the connection, Signed in, lit by [lit], and the certificate.
 */
@Composable
private fun AddressSheet(url: String, modifier: Modifier, lit: () -> Float) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(colors.surfaceContainerLow)
            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .align(Alignment.CenterHorizontally)
                .size(width = 24.dp, height = 3.dp)
                .clip(RoundedCornerShape(50))
                .background(colors.onSurfaceVariant.copy(alpha = 0.4f)),
        )
        MockText(stringResource(R.string.browser_address_title), size = 11.sp, weight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surfaceVariant).padding(6.dp)) {
            AddressText(url)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SheetButton(stringResource(R.string.browser_copy_short), filled = true)
            SheetButton(stringResource(R.string.browser_share_short), filled = false)
            SheetButton(stringResource(R.string.browser_open_external_short), filled = false)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHigh)) {
            InfoRow(Icons.Filled.Lock, stringResource(R.string.browser_connection_secure), stringResource(R.string.browser_connection_secure_detail))
            HorizontalDivider(color = colors.outlineVariant)
            InfoRow(Icons.Filled.Person, stringResource(R.string.browser_signed_in), detail = null, lit = lit)
            HorizontalDivider(color = colors.outlineVariant)
            InfoRow(Icons.Filled.VerifiedUser, stringResource(R.string.browser_certificate), detail = null, arrow = true)
        }
    }
}

/** The address in monospace, as the sheet shows it; one line here, its end cut. */
@Composable
private fun AddressText(url: String) {
    val size = with(LocalDensity.current) { 8.dp.toSp() }
    Text(
        url,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = FontFamily.Monospace,
        fontSize = size,
        lineHeight = size * 1.3f,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RowScope.SheetButton(label: String, filled: Boolean) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .weight(1f)
            .height(18.dp)
            .clip(shape)
            .then(if (filled) Modifier.background(colors.primary) else Modifier.border(1.dp, colors.outline, shape)),
        contentAlignment = Alignment.Center,
    ) {
        MockText(label, size = 8.sp, color = if (filled) colors.onPrimary else colors.primary)
    }
}

/** A row of the connection card: [icon], [title] and its [detail]; lit by [lit]; with a chevron when it opens a page. */
@Composable
private fun InfoRow(icon: ImageVector, title: String, detail: String?, lit: () -> Float = { 0f }, arrow: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind { drawRect(colors.primary.copy(alpha = 0.2f * lit())) }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(11.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            MockText(title, size = 9.sp)
            if (detail != null) MockText(detail, size = 8.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
        }
        if (arrow) Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(11.dp))
    }
}

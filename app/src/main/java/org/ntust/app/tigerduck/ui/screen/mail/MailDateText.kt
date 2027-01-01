package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import org.ntust.app.tigerduck.ui.component.spokenAs
import java.time.Instant

/** When a mail was sent, as its row has it or, [inFull], its page; TalkBack says it in words. */
@Composable
internal fun MailDateText(sent: Instant?, color: Color, inFull: Boolean = false) {
    val locale = LocalConfiguration.current.locales[0]
    Text(
        text = if (inFull) MailDateFormat.full(sent) else MailDateFormat.short(sent),
        modifier = Modifier.spokenAs(if (inFull) MailDateFormat.spokenFull(sent, locale) else MailDateFormat.spokenShort(sent, locale)),
        style = MaterialTheme.typography.labelSmall,
        color = color,
    )
}

package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.mail.listingUndrawn
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.sanitize.HtmlSanitizer
import org.ntust.app.tigerduck.mail.sanitize.MailReadableHtml
import org.ntust.app.tigerduck.mail.sanitize.PlainTextLinks
import org.ntust.app.tigerduck.mail.warning.MailWarnings
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.Content

/** What [renderMail] made, the page it chose for the mail if the mail had none yet, and the page it drew. */
internal class RenderedMail(val content: Content.Ready, val viewInLight: Boolean?, val page: MailHtmlTheme) {
    /** The mail with its links as text, for a page that opens none. */
    fun withoutLinks() = RenderedMail(
        content.copy(document = content.document?.let(MailHtmlDocument::withoutLinks), plainLinks = emptyList()), viewInLight, page,
    )
}

/**
 * Turns a fetched body into the [Content.Ready] the screen renders, on the page this mail is
 * shown on: the one already chosen ([chosen]), or else the one its colors choose, so the first
 * document is already the right one. Its attachments are the mail's, and the images of it that
 * the page does not draw ([listingUndrawn]).
 *
 * For the IO dispatcher, entirely. Every step here is a jsoup parse or worse over a string the
 * *sender* chose: the sanitizer's parse plus `Cleaner` plus its per-element CSS filter,
 * [MailReadableHtml]'s parse and color search, [MailHtmlDocument.build]'s link parses and its
 * Base64-encoding of every inline image into the document string, another parse for the plain-text
 * fallback, and the link/warning scan on top. `viewModelScope.launch` resumes on
 * `Main.immediate`, so with none of this hopped off it, a mail with a large HTML part and a few
 * MB of inline images janked and could ANR -- on attacker-chosen input.
 */
internal fun renderMail(
    summary: MailSummary,
    fetched: MailBody,
    allowRemote: Boolean,
    app: MailHtmlTheme,
    chosen: Boolean?,
    mailDomain: String,
): RenderedMail {
    val html = fetched.html?.let { HtmlSanitizer.sanitize(it, allowRemoteImages = allowRemote) }
    val body = fetched.listingUndrawn(html?.html)
    val readable = html?.let { MailReadableHtml(it.html) }
    val inLight = chosen ?: readable?.setsColors
    val page = app.page(inLight == true)
    val document = readable?.let { MailHtmlDocument.build(it, body.inlineImages, allowRemote, page) }
    val plain = body.plain ?: html?.let { HtmlSanitizer.plainText(it.html) }.orEmpty()
    val warnings = MailWarnings.evaluate(
        summary.from, summary.subject, plain, html?.links.orEmpty(), body.attachments, summary.returnPath,
        domain = mailDomain,
    )
    return RenderedMail(Content.Ready(summary, body, html, document, plain, warnings, PlainTextLinks.find(plain)), inLight, page)
}

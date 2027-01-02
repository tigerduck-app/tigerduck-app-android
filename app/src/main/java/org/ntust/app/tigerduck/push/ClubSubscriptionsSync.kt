// The `club_subscriptions` settings document (`GET/PUT …/settings/club_subscriptions`): a stamped
// document ([syncStampedDocument]), as on iOS (ClubSubscriptionsSync.swift, the Apple repo's
// docs/decisions/0030).

package org.ntust.app.tigerduck.push

import com.google.gson.JsonObject
import org.ntust.app.tigerduck.clubs.ClubSubscriptionsDocument
import org.ntust.app.tigerduck.clubs.ClubSubscriptionsWire
import java.time.Instant

/** The settings-document namespace of the club subscriptions. */
internal const val CLUB_SUBSCRIPTIONS_NAMESPACE = "club_subscriptions"

/** The club document's JSON ([ClubSubscriptionsWire]) and merge ([ClubSubscriptionsDocument.merged]). */
internal object ClubSubscriptionsCodec : StampedDocumentCodec<ClubSubscriptionsDocument> {
    override val namespace: String = CLUB_SUBSCRIPTIONS_NAMESPACE

    override fun read(root: JsonObject): ClubSubscriptionsDocument = ClubSubscriptionsWire.read(root)

    override fun json(document: ClubSubscriptionsDocument): JsonObject = ClubSubscriptionsWire.json(document)

    override fun merged(local: ClubSubscriptionsDocument, server: ClubSubscriptionsDocument): ClubSubscriptionsDocument =
        ClubSubscriptionsDocument.merged(local = local, server = server)

    override fun unexpired(document: ClubSubscriptionsDocument, now: Instant): ClubSubscriptionsDocument = document.unexpired(now)
}

/** The club document's one sync step: [syncStampedDocument] with [ClubSubscriptionsCodec]. */
internal suspend fun syncClubSubscriptions(
    local: ClubSubscriptionsDocument,
    transport: SettingsDocumentTransport,
    now: Instant = Instant.now(),
    mayWrite: () -> Boolean,
): ClubSubscriptionsDocument? = syncStampedDocument(local, ClubSubscriptionsCodec, transport, now = now, mayWrite = mayWrite)

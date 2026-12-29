package org.ntust.app.tigerduck.academic

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.guardedBy
import org.ntust.app.tigerduck.auth.isSessionRefused
import org.ntust.app.tigerduck.auth.retryingAfterRelogin
import org.ntust.app.tigerduck.data.model.CalendarEvent
import org.ntust.app.tigerduck.data.model.EventSource
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.sync.SyncPolicies
import java.time.LocalDate
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The school's published calendar from TigerDuck's backend, `GET calendar/school-events`, which
 * takes it from the school's own file, as the iPhone reads it (tigerduck-app#1322). It goes with
 * the session like the bulletins on the build that holds one ([usesSession]), and without one
 * otherwise, F-Droid's included.
 */
@Singleton
class SchoolEventsClient internal constructor(
    baseClient: OkHttpClient,
    private val prefs: AppPreferences,
    private val authTokenManager: AuthTokenManager,
    private val usesSession: Boolean,
) {
    @Inject constructor(baseClient: OkHttpClient, prefs: AppPreferences, authTokenManager: AuthTokenManager, policies: SyncPolicies) :
        this(baseClient, prefs, authTokenManager, policies.current.flavorSyncs)

    private val api = BackendServices(
        AcademicCalendarApi::class.java,
        baseClient.newBuilder().cache(null).guardedBy(authTokenManager).build(),
    )

    private class Kept(val base: String, val etag: String, val events: List<CalendarEvent>)

    // The last answer with its ETag, for the app's run: a 304 says these still hold.
    @Volatile
    private var kept: Kept? = null

    /**
     * This academic year's events, one for each day; null when the backend answers only a session
     * this request had not. Throws for any other failure, a backend with no calendar yet included.
     */
    suspend fun events(signIn: SignIn): List<CalendarEvent>? {
        if (usesSession) {
            try {
                return retryingAfterRelogin(signIn, authTokenManager::signInAgain) { pinned ->
                    fetch(pinned, authTokenManager.requireAuthHeader(pinned))
                }
            } catch (e: Exception) {
                if (e !is NotSignedInException && !e.isSessionRefused()) throw e
            }
        }
        return try {
            fetch(signIn, auth = null)
        } catch (e: BackendException) {
            if (e.isSessionRefused()) null else throw e
        }
    }

    private suspend fun fetch(signIn: SignIn, auth: String?): List<CalendarEvent> = withContext(Dispatchers.IO) {
        if (!signIn.isCurrent) throw NotSignedInException()
        val base = resolveAnnouncementEndpoint(prefs).url
        val last = kept?.takeIf { it.base == base }
        api.at(base).schoolEvents(auth, "application/json", last?.etag).execute().use { response ->
            if (response.code == HTTP_NOT_MODIFIED && last != null) return@use last.events
            if (!response.isSuccessful) throw BackendException(BackendError.of(response), "school events: HTTP ${response.code}")
            eventsIn(response.body.string()).also { events ->
                kept = response.header("ETag")?.let { Kept(base, it, events) }
            }
        }
    }

    internal companion object {
        private const val HTTP_NOT_MODIFIED = 304

        // The most days one event is drawn on, against a wrong end.
        private const val MAX_DAYS = 366L

        /** The events of an answer's [body], each day of one from its `start` to its `end`, both included; one that cannot be read is left out. */
        fun eventsIn(body: String): List<CalendarEvent> =
            JsonParser.parseString(body).asJsonObject.getAsJsonArray("events")
                .flatMap { row -> runCatching { days(row.asJsonObject) }.getOrDefault(emptyList()) }

        private fun days(event: JsonObject): List<CalendarEvent> {
            val id = event.get("id").asString
            val title = event.get("title").asString
            val first = LocalDate.parse(event.get("start").asString)
            val last = LocalDate.parse(event.get("end").asString)
            return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last && it < first.plusDays(MAX_DAYS) }.map { day ->
                CalendarEvent(
                    eventId = if (first == last) id else "$id-$day",
                    title = title,
                    date = Date.from(day.atStartOfDay(TaipeiClock.zone).toInstant()),
                    sourceRaw = EventSource.SCHOOL.raw,
                )
            }.toList()
        }
    }
}

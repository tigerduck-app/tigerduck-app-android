package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationMatrix.Method
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationMatrix.Preference
import org.ntust.app.tigerduck.shared.account.SignInSeries

/**
 * The student's Moodle notification preferences, as iOS's MoodleNotificationPreferencesService
 * (tigerduck-app's MoodleNotificationPreferencesServiceTests): the read in the app's language, the
 * value a write sends for a row, and an answer that did not store it. No request leaves the test.
 */
class MoodleNotificationPreferencesTest {

    private class Sent(val function: String?, val form: List<Pair<String, String>>)

    private val sent = mutableListOf<Sent>()

    private fun client(answer: String) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val form = request.body as? FormBody
        sent += Sent(
            request.url.queryParameter("wsfunction"),
            form?.let { body -> (0 until body.size).map { body.name(it) to body.value(it) } }.orEmpty(),
        )
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("")
            .body(answer.toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private val tokens = object : MoodleWebservice.TokenSource {
        override fun stored() = "t1"
        override suspend fun renew(rejected: String?) = throw AssertionError("no token is fetched")
    }

    private fun service(answer: String) = MoodleNotificationPreferences(MoodleWebservice({ client(answer) }, tokens))

    private fun preference(key: String, enabled: Set<String>, locked: Set<String> = emptySet()) = Preference(
        key = "message_provider_$key", name = key, processors = listOf("popup", "email", "airnotifier"),
        enabled = enabled, locked = locked,
    )

    /** The parameters after the token, which goes first. */
    private fun Sent.params() = form.drop(1)

    private fun write(key: String, value: String, language: String = "en") = listOf(
        "preferences[0][type]" to "message_provider_${key}_enabled",
        "preferences[0][value]" to value,
        "moodlewssettinglang" to language,
    )

    @Test
    fun `the read asks Moodle for its names in the app's language`() = runTest {
        for ((chinese, language) in listOf(true to "zh_tw", false to "en")) {
            sent.clear()
            service(MoodleNotificationFixtures.ANSWER).matrix(chinese)

            assertEquals(MoodleNotificationPreferences.READ_FUNCTION, sent.single().function)
            assertEquals(listOf("wstoken" to "t1", "moodlewssettinglang" to language), sent.single().form)
        }
    }

    @Test
    fun `the read hides Moodle's own app push, keeps the server's order and leaves out an empty component`() = runTest {
        val matrix = service(MoodleNotificationFixtures.ANSWER).matrix(chinese = false)

        assertEquals(listOf(Method("popup", "Web"), Method("email", "Email")), matrix.methods)
        assertEquals(listOf("Assignment", "System"), matrix.components.map { it.name })
        assertFalse(matrix.disablesAll)
        assertEquals(
            Preference(
                key = "message_provider_mod_assign_assign_notification", name = "Assignment notifications",
                processors = listOf("popup", "email", "airnotifier"), enabled = setOf("popup", "airnotifier"), locked = emptySet(),
            ),
            matrix.components.first().preferences.first(),
        )
        assertEquals(setOf("email"), matrix.components.last().preferences.first().locked)
    }

    @Test
    fun `a row the app cannot read is left out, not the whole answer`() = runTest {
        val answer = """{"preferences": {"disableall": 1,
          "processors": [{"displayname": "Web", "name": "popup"}, {"name": 5}],
          "components": [{"displayname": "Forum", "notifications": [
            {"displayname": "No key", "processors": []},
            {"displayname": "Posts", "preferencekey": "message_provider_mod_forum_posts", "future": {"a": 1},
             "processors": [{"name": "popup", "enabled": 1, "locked": false}, "junk"]}
          ]}]}, "warnings": []}"""

        val matrix = service(answer).matrix(chinese = false)

        assertEquals(listOf(Method("popup", "Web")), matrix.methods)
        assertEquals(listOf("message_provider_mod_forum_posts"), matrix.components.single().preferences.map { it.key })
        assertEquals(setOf("popup"), matrix.components.single().preferences.single().enabled)
        assertTrue(matrix.disablesAll)
    }

    @Test
    fun `an answer with no preferences is malformed`() = runTest {
        val failure = runCatching { service("""{"warnings": []}""").matrix(chinese = false) }.exceptionOrNull()

        assertTrue("$failure", failure is MoodleWebserviceError.MalformedResponse)
    }

    @Test
    fun `a switch turned on sends every processor then enabled, the hidden one kept, in the app's language`() = runTest {
        val row = preference("mod_forum_posts", enabled = setOf("popup", "airnotifier"))

        service("null").save(row.setting("email", on = true), chinese = true, signIn = SignInSeries().current)

        assertEquals(MoodleNotificationPreferences.WRITE_FUNCTION, sent.single().function)
        assertEquals(write("mod_forum_posts", "popup,email,airnotifier", language = "zh_tw"), sent.single().params())
    }

    @Test
    fun `the last processor turned off sends none, as Moodle's own page does`() = runTest {
        val row = preference("mod_forum_posts", enabled = setOf("email"))

        service("null").save(row.setting("email", on = false), chinese = false, signIn = SignInSeries().current)

        assertEquals(write("mod_forum_posts", "none"), sent.single().params())
    }

    @Test
    fun `a switch turned off keeps the hidden processor on`() = runTest {
        val row = preference("mod_forum_posts", enabled = setOf("popup", "airnotifier"))

        service("null").save(row.setting("popup", on = false), chinese = false, signIn = SignInSeries().current)

        assertEquals(write("mod_forum_posts", "airnotifier"), sent.single().params())
    }

    @Test
    fun `a locked processor is left out of the value, as Moodle's own page leaves it out`() {
        val row = preference("moodle_reportbuilderschedule", enabled = setOf("email"), locked = setOf("email"))

        assertEquals("popup", MoodleNotificationPreferences.enabledValue(row.setting("popup", on = true)))
        assertEquals("none", MoodleNotificationPreferences.enabledValue(row))
    }

    @Test
    fun `an answer with a warning is a failed write, with Moodle's own words for it`() = runTest {
        val answer = """{"warnings": [{"item": "user", "warningcode": "nopermission", "message": "Sorry, you may not change this."}]}"""
        val row = preference("mod_forum_posts", enabled = emptySet())

        val failure = runCatching { service(answer).save(row, chinese = false, signIn = SignInSeries().current) }.exceptionOrNull()

        assertTrue("$failure", failure is MoodleWebserviceError.Declined)
        failure as MoodleWebserviceError.Declined
        assertEquals("nopermission", failure.code)
        assertEquals("Sorry, you may not change this.", failure.reason)
        // Moodle's words stay out of the exception's message, which logs read.
        assertFalse(failure.message.orEmpty().contains("Sorry"))
    }

    @Test
    fun `a warning without words or a code is still a failed write`() = runTest {
        val row = preference("mod_forum_posts", enabled = emptySet())

        val failure = runCatching {
            service("""{"warnings": [{"item": "user"}]}""").save(row, chinese = false, signIn = SignInSeries().current)
        }.exceptionOrNull()

        assertTrue("$failure", failure is MoodleWebserviceError.Declined)
        failure as MoodleWebserviceError.Declined
        assertEquals(null, failure.code)
        assertEquals(null, failure.reason)
    }

    @Test
    fun `an answer with no warnings stored the write`() = runTest {
        val row = preference("mod_forum_posts", enabled = emptySet())

        service("""{"warnings": []}""").save(row, chinese = false, signIn = SignInSeries().current)

        assertEquals(1, sent.size)
    }

    @Test
    fun `a write whose sign-in has ended is not sent`() = runTest {
        val ended = SignInSeries().also { it.end() }.current
        val row = preference("mod_forum_posts", enabled = emptySet())

        val failure = runCatching { service("null").save(row, chinese = false, signIn = ended) }.exceptionOrNull()

        assertTrue("$failure", failure is CancellationException)
        assertTrue(sent.isEmpty())
    }
}

/** Names and keys as NTUST's Moodle 4.5 gives them, as iOS's MoodleNotificationFixtures; the switch states are made up. */
internal object MoodleNotificationFixtures {
    const val ANSWER = """
    {"preferences": {"userid": 3, "disableall": 0,
      "processors": [
        {"displayname": "Web", "name": "popup", "hassettings": false, "contextid": 9, "userconfigured": 1},
        {"displayname": "Email", "name": "email", "hassettings": true, "contextid": 9, "userconfigured": 1},
        {"displayname": "Mobile", "name": "airnotifier", "hassettings": false, "contextid": 9, "userconfigured": 1}
      ],
      "components": [
        {"displayname": "Assignment", "notifications": [
          {"displayname": "Assignment notifications", "preferencekey": "message_provider_mod_assign_assign_notification",
           "processors": [
             {"displayname": "Web", "name": "popup", "locked": false, "userconfigured": 1, "enabled": true},
             {"displayname": "Email", "name": "email", "locked": false, "userconfigured": 1, "enabled": false},
             {"displayname": "Mobile", "name": "airnotifier", "locked": false, "userconfigured": 1, "enabled": true}
           ]},
          {"displayname": "Assignment due soon notification", "preferencekey": "message_provider_mod_assign_assign_due_soon",
           "processors": [
             {"displayname": "Web", "name": "popup", "locked": false, "userconfigured": 1, "enabled": true},
             {"displayname": "Email", "name": "email", "locked": false, "userconfigured": 1, "enabled": true},
             {"displayname": "Mobile", "name": "airnotifier", "locked": false, "userconfigured": 1, "enabled": false}
           ]}
        ]},
        {"displayname": "Lesson", "notifications": []},
        {"displayname": "System", "notifications": [
          {"displayname": "Custom report builder schedules", "preferencekey": "message_provider_moodle_reportbuilderschedule",
           "processors": [
             {"displayname": "Web", "name": "popup", "locked": false, "userconfigured": 1, "enabled": false},
             {"displayname": "Email", "name": "email", "locked": true, "lockedmessage": "Locked on", "userconfigured": 1,
              "enabled": true},
             {"displayname": "Mobile", "name": "airnotifier", "locked": false, "userconfigured": 1, "enabled": false}
           ]}
        ]}
      ]},
     "warnings": []}
    """
}

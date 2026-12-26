package org.ntust.app.tigerduck.network.moodle

import com.google.gson.Gson
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The materials the live API hands the cache hold neither the account's token nor its private
 * access key: a label or a summary that still holds one is left out. iOS `credentialValues`.
 */
class MoodleMaterialsCredentialsTest {

    private val token = "0f3a9c51d2e84b7a9c0d1e2f3a4b5c6d"
    private val key = "KEYVALUE9"

    private val contents = """
        [{"id": 300, "name": "Week 1", "visible": 1, "section": 1, "uservisible": true,
          "summary": "<p>Code TOKEN</p>", "modules": [
           {"id": 9701, "name": "Nested", "instance": 901, "visible": 1, "uservisible": true, "modname": "label",
            "description": "<a href=\"https://example.com/r?u=https%3A%2F%2Fmoodle2.ntust.edu.tw%2Fpluginfile.php%2F1%2Fa.pdf%3Ftoken%3DTOKEN\">Notes</a>"},
           {"id": 9702, "name": "Key", "instance": 902, "visible": 1, "uservisible": true, "modname": "label",
            "description": "<p>Key KEYVALUE9</p>"},
           {"id": 9703, "name": "Site", "instance": 903, "visible": 1, "uservisible": true, "modname": "label",
            "description": "<a href=\"https://user:pw@example.com/x\">Site</a>"}
         ]}]
    """.replace("TOKEN", token)

    /** What `core_course_get_contents` answers. */
    private var answer = contents

    /** Whether the site info call fails, as it may at the moment a renewed token is first used. */
    private var siteInfoFails = false

    /** The site info's `userprivateaccesskey` as JSON, or null to leave it out. */
    private var keyJson: String? = "\"$key\""

    /** The token the site still takes; another is answered `invalidtoken`. */
    private var liveToken = token

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val form = chain.request().body as? FormBody
        fun field(name: String) = form?.let { f -> (0 until f.size).firstOrNull { f.name(it) == name }?.let(f::value) }
        val function = field("wsfunction") ?: chain.request().url.queryParameter("wsfunction")
        val (code, body) = when {
            function == MoodleWebservice.SITE_INFO_FUNCTION && siteInfoFails -> 500 to "<html>busy</html>"
            field("wstoken") != liveToken -> 200 to """{"errorcode": "invalidtoken", "message": "x"}"""
            function == MoodleWebservice.SITE_INFO_FUNCTION ->
                200 to """{"userid": 7, "functions": []${keyJson?.let { ", \"userprivateaccesskey\": $it" }.orEmpty()}}"""
            function == MoodleCourseApi.CONTENTS_FUNCTION -> 200 to answer
            else -> 200 to "{}"
        }
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private val tokens = object : MoodleWebservice.TokenSource {
        var stored = token
        override fun stored() = stored
        override suspend fun renew(rejected: String?) = liveToken.also { stored = it }
    }

    @Test
    fun `the materials kept hold no token or key in a file's address, on any port of the site's host`() = runTest {
        answer = """
            [{"id": 301, "name": "Week 2", "visible": 1, "section": 2, "uservisible": true, "modules": [
               {"id": 9711, "name": "Slides", "instance": 911, "visible": 1, "uservisible": true, "modname": "resource",
                "contents": [{"type": "file", "filename": "a.pdf", "filesize": 9, "mimetype": "application/pdf",
                  "fileurl": "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/12/mod_resource/content/1/a.pdf?token=TOKEN&forcedownload=1"}]},
               {"id": 9712, "name": "Notes", "instance": 912, "visible": 1, "uservisible": true, "modname": "folder",
                "contents": [
                  {"type": "file", "filename": "b.pdf", "filesize": 9,
                   "fileurl": "https://moodle2.ntust.edu.tw/tokenpluginfile.php/KEYVALUE9/12/mod_folder/content/0/b.pdf"},
                  {"type": "file", "filename": "c.pdf", "filesize": 9,
                   "fileurl": "https://moodle2.ntust.edu.tw:8443/webservice/pluginfile.php/12/mod_folder/content/0/c.pdf?WsToken=TOKEN"}]}
             ]}]
        """.replace("TOKEN", token)
        val api = LiveMoodleCourseApi(MoodleWebservice({ client }, tokens))

        val kept = Gson().toJson(org.ntust.app.tigerduck.network.moodle.MoodlePageTexts.cacheable(api.materials(20120, shown = null)))
        val urls = api.materials(20120, shown = null).sections.flatMap { s -> s.materials.flatMap { m -> m.files.map { it.url } } }

        for (secret in listOf(token, key, "token=", "tokenpluginfile")) assertFalse("$secret in $kept", kept.contains(secret, ignoreCase = true))
        assertEquals(
            listOf(
                "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/12/mod_resource/content/1/a.pdf?forcedownload=1",
                "https://moodle2.ntust.edu.tw/pluginfile.php/12/mod_folder/content/0/b.pdf",
                "https://moodle2.ntust.edu.tw:8443/webservice/pluginfile.php/12/mod_folder/content/0/c.pdf",
            ),
            urls,
        )
    }

    @Test
    fun `a label or summary still holding the token or access key is left out, and a link loses its user information`() = runTest {
        val api = LiveMoodleCourseApi(MoodleWebservice({ client }, tokens))

        val materials = api.materials(20120, shown = null)

        val section = materials.sections.single()
        assertNull(section.summary)
        assertEquals(listOf(9703), section.materials.map { it.id })
        val stored = Gson().toJson(materials)
        for (secret in listOf(token, key, "user:pw")) assertFalse("$secret is stored", stored.contains(secret))
    }

    @Test
    fun `a site info lookup that fails, as a renewed token's may, is a failed read, not a list to show`() = runTest {
        tokens.stored = "1111aaaa2222bbbb3333cccc4444dddd"
        siteInfoFails = true
        val api = LiveMoodleCourseApi(MoodleWebservice({ client }, tokens))

        val failure = runCatching { api.materials(20120, shown = null) }.exceptionOrNull()

        assertTrue("$failure", failure is org.ntust.app.tigerduck.network.MoodleWebserviceError.HttpStatus)
    }

    @Test
    fun `an access key the site info gives is a known one`() = runTest {
        val api = LiveMoodleCourseApi(MoodleWebservice({ client }, tokens))

        assertFalse(api.materials(20120, shown = null).pageTextUnchecked)
    }

    @Test
    fun `a site info whose access key is missing, blank or not a string leaves the page text unchecked`() = runTest {
        for (answer in listOf(null, "\"\"", "\"  \"", "123", "{\"a\": 1}", "null")) {
            keyJson = answer
            val api = LiveMoodleCourseApi(MoodleWebservice({ client }, tokens))

            val materials = api.materials(20120, shown = null)

            assertTrue("$answer", materials.pageTextUnchecked)
            assertFalse("$answer", materials.staysInMemory)
            // Shown from memory, never kept.
            assertEquals("Key KEYVALUE9", materials.sections.single().materials.single { it.id == 9702 }.text?.text)
            val stored = Gson().toJson(MoodlePageTexts.cacheable(materials))
            for (secret in listOf(key, "Key ", "Code ")) assertFalse("$secret is stored", stored.contains(secret))
        }
    }
}

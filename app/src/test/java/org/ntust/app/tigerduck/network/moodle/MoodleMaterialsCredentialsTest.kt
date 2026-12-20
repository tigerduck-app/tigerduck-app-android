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

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val function = (chain.request().body as? FormBody)?.let { form ->
            (0 until form.size).firstOrNull { form.name(it) == "wsfunction" }?.let(form::value)
        } ?: chain.request().url.queryParameter("wsfunction")
        val body = when (function) {
            MoodleWebservice.SITE_INFO_FUNCTION -> """{"userid": 7, "functions": [], "userprivateaccesskey": "$key"}"""
            MoodleCourseApi.CONTENTS_FUNCTION -> contents
            else -> "{}"
        }
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private val tokens = object : MoodleWebservice.TokenSource {
        override fun stored() = token
        override suspend fun renew(rejected: String?) = token
    }

    @Test
    fun `a label or summary still holding the token or access key is left out, and a link loses its user information`() = runTest {
        val api = LiveMoodleCourseApi(MoodleWebservice({ client }, tokens))

        val materials = api.materials(20120)

        val section = materials.sections.single()
        assertNull(section.summary)
        assertEquals(listOf(9703), section.materials.map { it.id })
        val stored = Gson().toJson(materials)
        for (secret in listOf(token, key, "user:pw")) assertFalse("$secret is stored", stored.contains(secret))
    }
}

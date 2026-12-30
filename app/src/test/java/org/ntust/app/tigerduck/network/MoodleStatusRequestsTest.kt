package org.ntust.app.tigerduck.network

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.util.MAX_CONCURRENT_SCHOOL_REQUESTS
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/** A round's submission statuses, asked about several to a request (tigerduck-app#1319). */
class MoodleStatusRequestsTest {

    /** The assignments each request asked about, in the order sent. */
    private val together = CopyOnWriteArrayList<List<Int>>()
    private val singly = CopyOnWriteArrayList<Int>()

    /** The assignments Moodle refuses to tell of. */
    private var refused = emptySet<Int>()

    /** Answers a request for several in place of Moodle; null leaves it to Moodle. */
    private var answersTogether: (asked: List<Int>) -> Pair<Int, String>? = { null }

    private val clock = AtomicLong(1_000)

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val body = request.body as FormBody
        val form = (0 until body.size).associate { body.name(it) to body.value(it) }
        assertEquals("t1", form["wstoken"])
        val (code, answer) = when (val function = request.url.queryParameter("wsfunction")) {
            "tool_mobile_call_external_functions" -> {
                val asked = generateSequence(0) { it + 1 }.map { form["requests[$it][arguments]"] }.takeWhile { it != null }.map { arguments ->
                    val json = JsonParser.parseString(arguments).asJsonObject
                    assertEquals(USER, json["userid"].asInt)
                    json["assignid"].asInt
                }.toList()
                asked.indices.forEach { assertEquals("mod_assign_get_submission_status", form["requests[$it][function]"]) }
                together += asked
                answersTogether(asked) ?: (200 to moodleTogether(asked))
            }
            "mod_assign_get_submission_status" -> {
                val id = form.getValue("assignid").toInt()
                singly += id
                200 to if (id in refused) """{"exception":"e","errorcode":"nopermissions"}""" else status(id)
            }
            else -> error("unexpected $function")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(answer.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private fun status(id: Int) = """{"lastattempt":{"extensionduedate":$id},"warnings":[]}"""

    /** Moodle's answer to calls about [asked]: each one's up to and with the first it refuses. */
    private fun moodleTogether(asked: List<Int>): String {
        val answered = asked.takeWhile { it !in refused }.size + 1
        val responses = JsonArray()
        asked.take(answered).forEach { id ->
            responses.add(JsonObject().apply {
                addProperty("error", id in refused)
                if (id in refused) {
                    add("data", JsonNull.INSTANCE)
                    addProperty("exception", """{"errorcode":"nopermissions"}""")
                } else {
                    addProperty("data", status(id))
                }
            })
        }
        return JsonObject().apply { add("responses", responses) }.toString()
    }

    private fun ask(ids: List<Int>) = runBlocking(Dispatchers.IO) {
        MoodleStatusRequests(client, "t1", USER) { clock.incrementAndGet() }.ask(ids)
    }

    /** Each answer is its own assignment's: the fake writes the id in it. */
    private fun assertAnswered(expected: Collection<Int>, answers: Map<Int, MoodleStatusRequests.Answer>) {
        assertEquals(expected.toSet(), answers.keys)
        answers.forEach { (id, answer) -> assertEquals(id.toLong(), answer.status.lastattempt?.extensionduedate) }
    }

    @Test
    fun `many statuses go at most ten to a request, each answer its own assignment's`() {
        val ids = (1..73).toList()

        assertAnswered(ids, ask(ids))

        assertEquals(8, together.size)
        assertTrue(together.all { it.size <= 10 })
        assertEquals(ids, together.flatten().sorted())
        assertTrue(singly.isEmpty())
    }

    @Test
    fun `a few go one to a request, side by side`() {
        val ids = (1..MAX_CONCURRENT_SCHOOL_REQUESTS).toList()

        assertAnswered(ids, ask(ids))

        assertEquals(ids, singly.sorted())
        assertTrue(together.isEmpty())
    }

    @Test
    fun `the calls after one Moodle refuses are asked again without it`() {
        refused = setOf(5, 9)
        val ids = (1..40).toList()

        assertAnswered(ids - refused, ask(ids))

        val asked = together.flatten() + singly
        assertEquals("a refused one is asked about once", 1, asked.count { it == 5 })
        assertEquals("the one after it, refused in its turn, was asked again", 2, asked.count { it == 9 })
    }

    @Test
    fun `an answer to the calls asked again is dated by their own request`() {
        refused = setOf(1)
        val answers = ask((1..40).toList())

        // 1's request holds 5, 9 and on after it, which the second request brought.
        assertTrue(answers.getValue(5).sentAtMs > 1_000)
        assertEquals(together.size.toLong(), clock.get() - 1_000 - singly.size)
        assertTrue(answers.getValue(5).sentAtMs == answers.getValue(9).sentAtMs)
    }

    @Test
    fun `a round that was cancelled sends nothing more`() = runBlocking {
        val cancelled = CompletableDeferred<Unit>()
        answersTogether = { runBlocking { cancelled.await() }; 200 to """{"exception":"e","errorcode":"accessexception"}""" }
        val round = launch(Dispatchers.IO) { MoodleStatusRequests(client, "t1", USER) { clock.incrementAndGet() }.ask((1..40).toList()) }
        while (together.size < MAX_CONCURRENT_SCHOOL_REQUESTS) delay(5)
        round.cancel()
        cancelled.complete(Unit)
        round.join()

        assertEquals(emptyList<Int>(), singly.toList())
        assertEquals(MAX_CONCURRENT_SCHOOL_REQUESTS, together.size)
    }

    @Test
    fun `where Moodle refuses the function each is asked about by itself, the function no more`() {
        listOf("accessexception", "servicenotavailable", "enablewsdescription").forEach { code ->
            together.clear()
            singly.clear()
            answersTogether = { 200 to """{"exception":"e","errorcode":"$code"}""" }
            val ids = (1..73).toList()

            assertAnswered(ids, ask(ids))

            assertEquals(ids, singly.sorted())
            assertTrue("$code: at most the requests out at once", together.size <= MAX_CONCURRENT_SCHOOL_REQUESTS)
        }
    }

    @Test
    fun `an answer that holds none falls back too`() {
        answersTogether = { 200 to """{"responses":[]}""" }
        val ids = (1..12).toList()

        assertAnswered(ids, ask(ids))

        assertEquals(ids, singly.sorted())
    }

    @Test
    fun `a dead token, a server error or a lost connection leaves the request's out, and asks no more for them`() {
        val failures = listOf<(List<Int>) -> Pair<Int, String>?>(
            { 200 to """{"exception":"e","errorcode":"invalidtoken"}""" },
            { 503 to "" },
            { throw IOException("dropped") },
        )
        failures.forEach { failure ->
            together.clear()
            answersTogether = { asked -> if (1 in asked) failure(asked) else null }
            val ids = (1..40).toList()

            val answers = ask(ids)

            val lost = together.single { 1 in it }
            assertAnswered(ids - lost.toSet(), answers)
            assertTrue(singly.isEmpty())
        }
    }

    @Test
    fun `nothing to ask about asks nothing`() {
        assertTrue(ask(emptyList()).isEmpty())
        assertTrue(together.isEmpty() && singly.isEmpty())
    }

    private companion object {
        const val USER = 16045
    }
}

package org.ntust.app.tigerduck.evaluation

import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.ntust.app.tigerduck.util.JvmContext

/** The copy the backend sent last is read by only while it reads, passes the guard and is this endpoint's. */
class EvaluationRulesStoreTest {

    private val prefs = JvmContext().getSharedPreferences("course_evaluation_rules", 0)
    private var endpoint = "https://backend.example/v4"
    private val asked = mutableListOf<String?>()
    private var answer: suspend () -> RulesAnswer = { RulesAnswer.NotModified }

    private val served = EvaluationFixtures.text("CourseEvaluationRules.json")

    private fun withNote(note: String): String {
        val root = JsonParser.parseString(served).asJsonObject
        root.getAsJsonObject("list").add("withdrawn_notes", Gson().toJsonTree(listOf(note)))
        return Gson().toJson(root)
    }

    private fun kotlinx.coroutines.test.TestScope.store() = EvaluationRulesStore(prefs, { endpoint }, { _, etag ->
        asked += etag
        answer()
    }, backgroundScope)

    @Test
    fun `a served copy that passes is read by, and its ETag is sent next`() = runTest {
        val store = store()
        assertSame(BuiltInEvaluationRules.rules, store.current().rules)
        answer = { RulesAnswer.Document(withNote("退選"), "\"a\"") }
        store.refresh()
        assertEquals(listOf("退選"), store.current().rules.list.withdrawnNotes)
        assertEquals("\"a\"", store.current().etag)
        answer = { RulesAnswer.NotModified }
        store.refresh()
        assertEquals(listOf(null, "\"a\""), asked)
        assertEquals(listOf("退選"), store.current().rules.list.withdrawnNotes)
    }

    @Test
    fun `a copy that does not pass or does not read is not kept, and the one before stays`() = runTest {
        val store = store()
        answer = { RulesAnswer.Document(withNote("退選"), "\"a\"") }
        store.refresh()
        val reversed = JsonParser.parseString(served).asJsonObject.apply { addProperty("schema", 2) }
        answer = { RulesAnswer.Document(Gson().toJson(reversed), "\"b\"") }
        store.refresh()
        answer = { RulesAnswer.Document("{", "\"c\"") }
        store.refresh()
        answer = { throw java.io.IOException("offline") }
        store.refresh()
        assertEquals("\"a\"", store.current().etag)
        assertEquals(listOf("退選"), store.current().rules.list.withdrawnNotes)
    }

    @Test
    fun `a stored copy the guard refuses, as a later build's guard may, is read as the built-in rules`() = runTest {
        prefs.edit().putString("payload", served.replace("\"schema\": 1", "\"schema\": 2"))
            .putString("etag", "\"b\"").putString("endpoint", endpoint).apply()
        val store = store()
        assertSame(BuiltInEvaluationRules.rules, store.current().rules)
        assertNull(store.current().etag)
    }

    @Test
    fun `another endpoint's copy is not used, nor its ETag sent`() = runTest {
        val store = store()
        answer = { RulesAnswer.Document(withNote("退選"), "\"a\"") }
        store.refresh()
        endpoint = "https://other.example/v4"
        assertSame(BuiltInEvaluationRules.rules, store.current().rules)
        answer = { RulesAnswer.NotModified }
        store.refresh()
        assertEquals(listOf(null, null), asked)
    }

    @Test
    fun `callers meanwhile wait on the one revalidation`() = runTest {
        val gate = CompletableDeferred<Unit>()
        answer = {
            gate.await()
            RulesAnswer.NotModified
        }
        val store = store()
        val first = async { store.refresh() }
        val second = async { store.refresh() }
        yield()
        gate.complete(Unit)
        first.await()
        second.await()
        assertEquals(1, asked.size)
    }
}

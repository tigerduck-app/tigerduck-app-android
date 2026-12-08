package org.ntust.app.tigerduck.crash

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A report as `POST /v4/crashes` takes it (tigerduck-backend `docs/api-v4.md`, "POST /crashes",
 * `server/routes/crashes.py`): the fields it lists and no other, each as the backend's schema
 * allows, so no upload is refused for a field (422).
 */
class CrashReportTest {

    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")

    private fun report(
        userId: String? = USER,
        exceptionType: String = "java.lang.IllegalStateException",
        frames: List<CrashFrame> = listOf(CrashFrame("org.ntust.app.tigerduck.Foo", "bar", location = "Foo.kt:12", inApp = true)),
        facts: DeviceFacts = this.facts,
    ) = CrashReport.of(
        id = "0f8fad5b-d9cb-469f-a165-70867728950e",
        userId = userId,
        source = CrashReport.Source.UNCAUGHT_HANDLER,
        facts = facts,
        exceptionType = exceptionType,
        occurredAtMs = 1_796_169_600_123L,
        frames = frames,
    )

    @Test
    fun `its JSON holds the backend's fields and no other`() {
        val json = report()!!.toJson()

        assertEquals(
            setOf(
                "client_report_id", "user_id", "source", "platform", "app_version", "app_build", "os_version",
                "model", "exception_type", "occurred_at", "frames",
            ),
            json.keyNames(),
        )
        assertEquals("0f8fad5b-d9cb-469f-a165-70867728950e", json.getString("client_report_id"))
        assertEquals(USER, json.getString("user_id"))
        assertEquals("uncaught_handler", json.getString("source"))
        assertEquals("android", json.getString("platform"))
        assertEquals("4.1.1", json.getString("app_version"))
        assertEquals("32", json.getString("app_build"))
        assertEquals("14", json.getString("os_version"))
        assertEquals("Google Pixel 8", json.getString("model"))
        assertEquals("java.lang.IllegalStateException", json.getString("exception_type"))
        assertEquals("an aware time, as the backend takes it", "2026-12-02T00:00:00.123Z", json.getString("occurred_at"))
        val frame = json.getJSONArray("frames").getJSONObject(0)
        assertEquals(setOf("image", "symbol", "location", "in_app"), frame.keyNames())
        assertTrue(frame.getBoolean("in_app"))
    }

    @Test
    fun `what a report does not know is left out, not sent empty`() {
        val json = report(userId = null, frames = listOf(CrashFrame("a.b")), facts = facts.copy(appBuild = null))!!.toJson()

        assertFalse(json.has("user_id"))
        assertFalse(json.has("app_build"))
        assertEquals("in_app only when it is certain", setOf("image"), json.getJSONArray("frames").getJSONObject(0).keyNames())
    }

    @Test
    fun `a native frame sends its offset and build id`() {
        val frame = CrashFrame("libc.so", "abort", offset = 0x4b2a8, buildId = "a87908b48b368e62")
        val json = report(frames = listOf(frame))!!.toJson().getJSONArray("frames").getJSONObject(0)

        assertEquals(0x4b2a8L, json.getLong("offset"))
        assertEquals("a87908b48b368e62", json.getString("build_id"))
    }

    @Test
    fun `a report read back from its JSON is the same report`() {
        val native = CrashFrame("libc.so", "abort", offset = 12, buildId = "abc0")
        val kept = report(frames = listOf(native, CrashFrame("org.ntust.app.tigerduck.Foo", "bar", location = "Foo.kt:1", inApp = true)))!!

        assertEquals(kept, CrashReport.fromJson(JSONObject(kept.toJson().toString())))
    }

    @Test
    fun `text the backend would refuse is cut to fit or left out`() {
        val long = "x".repeat(300)
        val made = report(
            exceptionType = "a.b.Type\u0000",
            frames = listOf(
                CrashFrame(image = "", symbol = "", location = "Foo.kt:1\n"),
                CrashFrame(image = long, symbol = long, offset = -1, buildId = "not hex", location = long),
            ),
            facts = DeviceFacts(appVersion = "4.1.1 beta", appBuild = "3 2", osVersion = "1\t4", model = long),
        )!!

        assertEquals("a.b.Type", made.exceptionType)
        assertEquals("the backend's fallback for a version it cannot take, as iOS's", "0", made.appVersion)
        assertNull(made.appBuild)
        assertEquals("14", made.osVersion)
        assertEquals(64, made.model.length)
        assertEquals("?", made.frames[0].image)
        assertNull(made.frames[0].symbol)
        assertEquals("Foo.kt:1", made.frames[0].location)
        assertEquals(128, made.frames[1].image.length)
        assertEquals(256, made.frames[1].symbol!!.length)
        assertEquals(256, made.frames[1].location!!.length)
        assertNull(made.frames[1].offset)
        assertNull(made.frames[1].buildId)
    }

    @Test
    fun `a type the backend would take for a message is never sent as one`() {
        assertEquals("a colon is how a message follows a type", "unknown", report(exceptionType = "Boom: it broke")!!.exceptionType)
        assertEquals("unknown", report(exceptionType = "")!!.exceptionType)
        val simple = "Outer\$".repeat(10) + "Inner"
        assertEquals("a long name keeps its class's own", simple, report(exceptionType = "org.ntust.app.tigerduck.".repeat(3) + simple)!!.exceptionType)
        val nested = "Outer\$".repeat(20) + "Inner"
        assertEquals("and the end of a longer one", nested.takeLast(96), report(exceptionType = "a.b.$nested")!!.exceptionType)
    }

    @Test
    fun `no frame is no report, and at most 64 frames are kept, top first`() {
        assertNull(report(frames = emptyList()))
        val many = (0 until 100).map { CrashFrame("a.B$it") }
        val kept = report(frames = many)!!.frames
        assertEquals(64, kept.size)
        assertEquals("a.B0", kept.first().image)
    }

    @Test
    fun `a JSON this build cannot read is no report`() {
        val good = report()!!.toJson()
        assertNotNull(CrashReport.fromJson(JSONObject(good.toString())))
        listOf("client_report_id", "source", "frames", "occurred_at", "exception_type").forEach { key ->
            val broken = JSONObject(good.toString()).apply { remove(key) }
            assertNull(key, CrashReport.fromJson(broken))
        }
        assertNull(CrashReport.fromJson(JSONObject(good.toString()).put("client_report_id", "short")))
        assertNull(CrashReport.fromJson(JSONObject(good.toString()).put("source", "metrickit")))
        assertNull(CrashReport.fromJson(JSONObject(good.toString()).put("frames", org.json.JSONArray())))
    }

    @Test
    fun `an anonymous copy names no account`() {
        assertNull(report()!!.anonymous().userId)
        assertFalse(report()!!.anonymous().toJson().has("user_id"))
    }

    private companion object {
        const val USER = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
    }
}

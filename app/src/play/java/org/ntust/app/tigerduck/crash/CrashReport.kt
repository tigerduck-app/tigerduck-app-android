package org.ntust.app.tigerduck.crash

import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.push.currentDeviceModel
import java.time.Instant

/** What every report says of the build and the phone it ran on. */
internal data class DeviceFacts(val appVersion: String, val appBuild: String?, val osVersion: String, val model: String) {
    companion object {
        /**
         * This build and this phone: the version name, so `-fdroid` would show; the version code;
         * Android's release number alone, as iOS sends `26.1.0`; the model as the registration
         * reports it ([currentDeviceModel]).
         */
        fun current() = DeviceFacts(
            appVersion = BuildConfig.VERSION_NAME,
            appBuild = BuildConfig.VERSION_CODE.toString(),
            osVersion = Build.VERSION.RELEASE.orEmpty(),
            model = currentDeviceModel().orEmpty(),
        )
    }
}

/**
 * One frame, top first: a Java or Kotlin frame's class as [image], its method as [symbol] and
 * `file:line` as [location]; a native frame's library as [image] with its function, its
 * [offset] (`rel_pc`) and the library's [buildId]. [inApp] is set only where it is certain.
 */
internal data class CrashFrame(
    val image: String,
    val symbol: String? = null,
    val offset: Long? = null,
    val buildId: String? = null,
    val location: String? = null,
    val inApp: Boolean = false,
)

/**
 * One crash as `POST /v4/crashes` takes it (tigerduck-backend `docs/api-v4.md`, "POST /crashes",
 * `server/routes/crashes.py`): the exception's type and the crashed thread's frames, never the
 * exception's message or the termination reason, which the backend refuses (a field it does not
 * list is a 422). Kept on disk as the same JSON it is sent as, read back by [fromJson].
 *
 * Made by [of] alone, which fits each field to what the backend takes, as iOS's `CrashReport`
 * does: text cut to its length with no control characters, an id the backend cannot take left
 * out, and a type that could carry a message replaced.
 */
internal data class CrashReport(
    /** `client_report_id`, a UUID: a report sent twice is stored once. */
    val id: String,
    /** The internal user id of the account the crashed launch had, or null. */
    val userId: String?,
    val source: Source,
    val appVersion: String,
    val appBuild: String?,
    val osVersion: String,
    val model: String,
    val exceptionType: String,
    val occurredAtMs: Long,
    val frames: List<CrashFrame>,
) {
    enum class Source(val wire: String) {
        /** A Java or Kotlin crash, written by [UncaughtCrashHandler]. */
        UNCAUGHT_HANDLER("uncaught_handler"),

        /** A native crash or an ANR, read from a later launch's exit info ([ExitInfos]). */
        EXIT_INFO("exit_info"),
    }

    /** The same report naming no account, as a signed-out upload sends it. */
    fun anonymous(): CrashReport = copy(userId = null)

    /** The report as the backend takes it, and as it waits on disk: what it does not know left out. */
    fun toJson(): JSONObject = JSONObject().apply {
        put("client_report_id", id)
        userId?.let { put("user_id", it) }
        put("source", source.wire)
        put("platform", PLATFORM)
        put("app_version", appVersion)
        appBuild?.let { put("app_build", it) }
        put("os_version", osVersion)
        put("model", model)
        put("exception_type", exceptionType)
        put("occurred_at", Instant.ofEpochMilli(occurredAtMs).toString())
        put("frames", JSONArray().apply { frames.forEach { put(it.toJson()) } })
    }

    companion object {
        private const val PLATFORM = "android"

        /** The backend's limit on a report's frames. */
        const val MAX_FRAMES = 64

        private val ID = Regex("[A-Za-z0-9_-]{8,64}")
        private val VERSION = Regex("[0-9A-Za-z.+_-]{1,32}")
        private val BUILD = Regex("[!-~]{1,32}")
        private val BUILD_ID = Regex("[0-9A-Fa-f-]{1,64}")
        private val USER_ID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

        /**
         * A report with every field fitted to the backend's schema; null with no frame, as iOS
         * drops a crash without a readable call stack. The first [MAX_FRAMES] frames are kept.
         */
        fun of(
            id: String,
            userId: String?,
            source: Source,
            facts: DeviceFacts,
            exceptionType: String,
            occurredAtMs: Long,
            frames: List<CrashFrame>,
        ): CrashReport? {
            if (frames.isEmpty() || !ID.matches(id)) return null
            return CrashReport(
                id = id,
                userId = userId?.takeIf(USER_ID::matches),
                source = source,
                // The backend's fallback for a version it cannot take, as iOS's.
                appVersion = facts.appVersion.takeIf(VERSION::matches) ?: "0",
                appBuild = facts.appBuild?.takeIf(BUILD::matches),
                osVersion = line(facts.osVersion, 32),
                model = line(facts.model, 64),
                exceptionType = typeName(exceptionType),
                occurredAtMs = occurredAtMs,
                frames = frames.take(MAX_FRAMES).map(::fitted),
            )
        }

        /** A report kept on disk; null for one this build cannot read, or the backend would refuse. */
        fun fromJson(json: JSONObject): CrashReport? = runCatching {
            val source = Source.entries.firstOrNull { it.wire == json.getString("source") } ?: return null
            val frames = json.getJSONArray("frames").let { array -> (0 until array.length()).map { frameOf(array.getJSONObject(it)) } }
            of(
                id = json.getString("client_report_id"),
                userId = json.optString("user_id").takeIf { json.has("user_id") },
                source = source,
                facts = DeviceFacts(
                    appVersion = json.getString("app_version"),
                    appBuild = json.optString("app_build").takeIf { json.has("app_build") },
                    osVersion = json.getString("os_version"),
                    model = json.getString("model"),
                ),
                exceptionType = json.getString("exception_type"),
                occurredAtMs = Instant.parse(json.getString("occurred_at")).toEpochMilli(),
                frames = frames,
            )
        }.getOrNull()

        private fun frameOf(json: JSONObject) = CrashFrame(
            image = json.getString("image"),
            symbol = json.optString("symbol").takeIf { json.has("symbol") },
            offset = json.optLong("offset").takeIf { json.has("offset") },
            buildId = json.optString("build_id").takeIf { json.has("build_id") },
            location = json.optString("location").takeIf { json.has("location") },
            inApp = json.optBoolean("in_app"),
        )

        private fun CrashFrame.toJson() = JSONObject().apply {
            put("image", image)
            symbol?.let { put("symbol", it) }
            offset?.let { put("offset", it) }
            buildId?.let { put("build_id", it) }
            location?.let { put("location", it) }
            if (inApp) put("in_app", true)
        }

        private fun fitted(frame: CrashFrame) = CrashFrame(
            image = line(frame.image, 128).ifEmpty { "?" },
            symbol = frame.symbol?.let { line(it, 256) }?.ifEmpty { null },
            offset = frame.offset?.takeIf { it >= 0 },
            buildId = frame.buildId?.takeIf(BUILD_ID::matches),
            location = frame.location?.let { line(it, 256) }?.ifEmpty { null },
            inApp = frame.inApp,
        )

        /**
         * A type as the backend takes it, at most 96 characters with no colon: a colon is how a
         * message follows a type (`Type: message`), so a name with one is no type and is not sent.
         * A longer name keeps its class's own, the part after the last dot, and the end of that.
         */
        internal fun typeName(name: String): String {
            val clean = line(name, Int.MAX_VALUE)
            if (clean.isEmpty() || ':' in clean) return "unknown"
            if (clean.length <= 96) return clean
            return clean.substringAfterLast('.').takeLast(96)
        }

        /** One line of at most [max] characters, as the backend stores text: no control characters. */
        internal fun line(text: String, max: Int): String {
            val kept = StringBuilder()
            var count = 0
            var index = 0
            while (index < text.length && count < max) {
                val point = text.codePointAt(index)
                index += Character.charCount(point)
                if (point < 0x20 || point == 0x7f) continue
                kept.appendCodePoint(point)
                count++
            }
            return kept.toString()
        }
    }
}

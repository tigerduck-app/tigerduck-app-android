package org.ntust.app.tigerduck.network.moodle

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The student's Moodle notification preferences, as iOS's MoodleNotificationPreferencesService:
 * read with every name in the app's language, and written one row at a time, under the token the
 * app holds for every Moodle call ([MoodleWebservice.withToken]).
 */
@Singleton
class MoodleNotificationPreferences @Inject constructor(private val webservice: MoodleWebservice) {

    /** The matrix, its names in Chinese for [chinese], else in English. */
    suspend fun matrix(chinese: Boolean): MoodleNotificationMatrix = webservice.withToken { token ->
        parse(webservice.call(READ_FUNCTION, token, listOf(language(chinese))))
    }

    /**
     * Stores [preference]'s switches: the whole processor list of its row, as Moodle's own page
     * sends it. Throws [CancellationException], sending nothing, once [signIn] has ended by the
     * time the token is in hand: the next account's token would store it as theirs. Moodle 4.5
     * answers `null`; an answer with a warning did not store it, and throws
     * [MoodleWebserviceError.Declined] with Moodle's own words for why.
     */
    suspend fun save(preference: MoodleNotificationMatrix.Preference, chinese: Boolean, signIn: SignIn) {
        val answer = webservice.withToken { token ->
            if (!signIn.isCurrent) throw CancellationException("the sign-in ended")
            webservice.call(
                WRITE_FUNCTION,
                token,
                listOf(
                    "preferences[0][type]" to preference.key + "_enabled",
                    "preferences[0][value]" to enabledValue(preference),
                    language(chinese),
                ),
            )
        }
        val warning = answer.objOrNull()?.get("warnings")?.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull() ?: return
        val said = warning.objOrNull()
        throw MoodleWebserviceError.Declined(code = said?.str("warningcode"), reason = said?.str("message"))
    }

    companion object {
        const val READ_FUNCTION = "core_message_get_user_notification_preferences"
        const val WRITE_FUNCTION = "core_user_update_user_preferences"

        /** The push channel of Moodle's own app, which this app does not receive. */
        val HIDDEN_METHODS = setOf("airnotifier")

        /**
         * What Moodle's own preferences page sends once every processor is off:
         * https://github.com/moodle/moodle/blob/MOODLE_405_STABLE/message/amd/src/notification_preference.js
         */
        const val NO_PROCESSOR = "none"

        /**
         * The row's enabled processors in the server's order, the hidden ones kept on as they were.
         * A locked one is left out, as Moodle's own page, which draws no switch to read for it:
         * https://github.com/moodle/moodle/blob/MOODLE_405_STABLE/message/templates/notification_preferences_component_notification.mustache
         */
        fun enabledValue(preference: MoodleNotificationMatrix.Preference): String {
            val names = preference.processors.filter { it in preference.enabled && it !in preference.locked }
            return if (names.isEmpty()) NO_PROCESSOR else names.joinToString(",")
        }

        private fun language(chinese: Boolean) = "moodlewssettinglang" to if (chinese) "zh_tw" else "en"

        /**
         * The read's answer. A method, a row or a processor the app cannot read is left out, not
         * the whole answer; an answer with no preferences at all is malformed.
         */
        internal fun parse(json: JsonElement): MoodleNotificationMatrix {
            val preferences = json.objOrNull()?.get("preferences")?.objOrNull()
                ?: throw MoodleWebserviceError.MalformedResponse("$READ_FUNCTION answered no preferences")
            val methods = preferences.objects("processors").mapNotNull { o ->
                val id = o.str("name") ?: return@mapNotNull null
                MoodleNotificationMatrix.Method(id, o.str("displayname") ?: id).takeIf { id !in HIDDEN_METHODS }
            }
            val components = preferences.objects("components").mapNotNull { o ->
                val rows = o.objects("notifications").mapNotNull(::preference)
                if (rows.isEmpty()) null else MoodleNotificationMatrix.Component(o.str("displayname").orEmpty(), rows)
            }
            return MoodleNotificationMatrix(methods, components, disablesAll = preferences.bool("disableall") == true)
        }

        private fun preference(o: JsonObject): MoodleNotificationMatrix.Preference? {
            val key = o.str("preferencekey")?.takeIf { it.isNotEmpty() } ?: return null
            val processors = o.objects("processors").mapNotNull { p -> p.str("name")?.let { it to p } }
            return MoodleNotificationMatrix.Preference(
                key = key,
                name = o.str("displayname") ?: key,
                processors = processors.map { it.first },
                enabled = processors.filter { it.second.bool("enabled") == true }.map { it.first }.toSet(),
                locked = processors.filter { it.second.bool("locked") == true }.map { it.first }.toSet(),
            )
        }

        private fun JsonElement.objOrNull(): JsonObject? = if (isJsonObject) asJsonObject else null

        private fun JsonObject.objects(key: String): List<JsonObject> =
            (get(key)?.takeIf { it.isJsonArray } as? JsonArray)?.mapNotNull { it.objOrNull() }.orEmpty()

        private fun JsonObject.str(key: String): String? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun JsonObject.bool(key: String): Boolean? {
            val p = get(key)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
            return when {
                p.isBoolean -> p.asBoolean
                p.isNumber -> p.asInt != 0
                else -> null
            }
        }
    }
}

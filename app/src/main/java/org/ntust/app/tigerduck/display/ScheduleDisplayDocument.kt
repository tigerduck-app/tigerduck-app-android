package org.ntust.app.tigerduck.display

import com.google.gson.JsonObject
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.push.StampedDocumentCodec
import org.ntust.app.tigerduck.push.later

/**
 * The `schedule_display` settings document: how the class table is drawn, each switch with the
 * time it was set, `{"room": {"value": false, "at": "2026-12-09T02:00:00.000Z"}}` (iOS's
 * ScheduleDisplayDocument.swift), and the course name size as `card_text_scale`, `{"value": 0.9,
 * "at": "…"}`, a multiple of each app's own default. One never changed has no entry and shows its
 * default.
 */
data class ScheduleDisplayDocument(
    val switches: Map<ClassTableSwitch, Stamped<Boolean>> = emptyMap(),
    /** As it was set, between the steps or out of the range too; what shows is the nearest step (`CourseNameScale`). */
    val cardTextScale: Stamped<Double>? = null,
) {
    val stamps: List<DocumentStamp> get() = switches.values.map { it.at } + listOfNotNull(cardTextScale?.at)
}

internal object ScheduleDisplayCodec : StampedDocumentCodec<ScheduleDisplayDocument> {
    override val namespace: String = "schedule_display"

    private const val SCALE_KEY = "card_text_scale"

    override fun read(root: JsonObject): ScheduleDisplayDocument = ScheduleDisplayDocument(
        switches = buildMap {
            for (switch in ClassTableSwitch.entries) {
                val entry = root.get(switch.wire)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val on = entry.get("value")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: continue
                val at = entry.stamp() ?: continue
                put(switch, Stamped(on, at))
            }
        },
        cardTextScale = root.get(SCALE_KEY)?.takeIf { it.isJsonObject }?.asJsonObject?.let { entry ->
            val scale = entry.get("value")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
            val at = entry.stamp()
            if (scale != null && at != null) Stamped(scale, at) else null
        },
    )

    override fun json(document: ScheduleDisplayDocument): JsonObject = JsonObject().apply {
        document.switches.forEach { (switch, stamped) ->
            add(switch.wire, JsonObject().apply {
                addProperty("value", stamped.value)
                addProperty("at", stamped.at.text)
            })
        }
        document.cardTextScale?.let { stamped ->
            add(SCALE_KEY, JsonObject().apply {
                addProperty("value", stamped.value)
                addProperty("at", stamped.at.text)
            })
        }
    }

    override fun merged(local: ScheduleDisplayDocument, server: ScheduleDisplayDocument): ScheduleDisplayDocument =
        ScheduleDisplayDocument(
            switches = buildMap {
                for (switch in ClassTableSwitch.entries) later(local.switches[switch], server.switches[switch])?.let { put(switch, it) }
            },
            cardTextScale = later(local.cardTextScale, server.cardTextScale),
        )
}

/** When this entry was set; null without a time this can read. */
internal fun JsonObject.stamp(): DocumentStamp? = get("at")?.stringOrNull()?.let(DocumentStamp::read)

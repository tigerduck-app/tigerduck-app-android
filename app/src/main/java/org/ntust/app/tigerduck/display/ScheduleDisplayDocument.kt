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
 * ScheduleDisplayDocument.swift). One never changed has no entry and shows its default. The Apple
 * apps' `card_text_scale` is not read here: Android keeps a course name size of its own, and every
 * write leaves theirs as it is (tigerduck-app-android#888).
 */
data class ScheduleDisplayDocument(val switches: Map<ClassTableSwitch, Stamped<Boolean>> = emptyMap()) {
    val stamps: List<DocumentStamp> get() = switches.values.map { it.at }
}

internal object ScheduleDisplayCodec : StampedDocumentCodec<ScheduleDisplayDocument> {
    override val namespace: String = "schedule_display"

    override fun read(root: JsonObject): ScheduleDisplayDocument = ScheduleDisplayDocument(
        buildMap {
            for (switch in ClassTableSwitch.entries) {
                val entry = root.get(switch.wire)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val on = entry.get("value")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: continue
                val at = entry.stamp() ?: continue
                put(switch, Stamped(on, at))
            }
        },
    )

    override fun json(document: ScheduleDisplayDocument): JsonObject = JsonObject().apply {
        document.switches.forEach { (switch, stamped) ->
            add(switch.wire, JsonObject().apply {
                addProperty("value", stamped.value)
                addProperty("at", stamped.at.text)
            })
        }
    }

    override fun merged(local: ScheduleDisplayDocument, server: ScheduleDisplayDocument): ScheduleDisplayDocument =
        ScheduleDisplayDocument(
            buildMap {
                for (switch in ClassTableSwitch.entries) later(local.switches[switch], server.switches[switch])?.let { put(switch, it) }
            },
        )
}

/** When this entry was set; null without a time this can read. */
internal fun JsonObject.stamp(): DocumentStamp? = get("at")?.stringOrNull()?.let(DocumentStamp::read)

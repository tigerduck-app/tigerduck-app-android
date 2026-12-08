package org.ntust.app.tigerduck.network.moodle

/**
 * The student's Moodle notification preferences, as Moodle's "Notification preferences" page
 * shows them, as iOS's MoodleNotificationMatrix. Every name is the server's, in the language the
 * read asked for. Read from each answer and never stored.
 */
data class MoodleNotificationMatrix(
    val methods: List<Method>,
    val components: List<Component>,
    /** Moodle's "Disable notifications", the account's `emailstop`: no switch changes while it is on. */
    val disablesAll: Boolean,
) {
    /** A delivery method, which Moodle calls a processor. */
    data class Method(val id: String, val name: String)

    data class Component(val name: String, val preferences: List<Preference>)

    data class Preference(
        val key: String,
        val name: String,
        /** Every processor of the row in the server's order, the hidden methods too. */
        val processors: List<String>,
        val enabled: Set<String>,
        val locked: Set<String>,
    ) {
        fun setting(method: String, on: Boolean): Preference = copy(enabled = if (on) enabled + method else enabled - method)
    }

    fun preference(key: String): Preference? = components.asSequence().flatMap { it.preferences }.firstOrNull { it.key == key }

    fun replacing(preference: Preference): MoodleNotificationMatrix = copy(
        components = components.map { component ->
            component.copy(preferences = component.preferences.map { if (it.key == preference.key) preference else it })
        },
    )
}

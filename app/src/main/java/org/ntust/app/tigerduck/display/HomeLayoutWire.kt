package org.ntust.app.tigerduck.display

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.HomeSection
import org.ntust.app.tigerduck.data.model.HomeSection.HomeSectionType
import org.ntust.app.tigerduck.data.model.WidgetItem

/**
 * Home's sections and the bottom bar's tabs as the `home_layout` document holds them, read and
 * written through Gson's tree, never by reflection. What this build does not show of a stored
 * value, such as a shortcut's size, a feature of a later version or a field, is carried over as it
 * was into what it writes.
 */
internal object HomeLayoutWire {
    private val types = mapOf(
        HomeSectionType.TODAY_COURSES to "todayCourses",
        HomeSectionType.UPCOMING_ASSIGNMENTS to "upcomingAssignments",
        HomeSectionType.QUICK_WIDGETS to "quickWidgets",
        HomeSectionType.CUSTOM to "custom",
    )
    private val typesByName = types.entries.associate { (type, name) -> name to type }

    /** The size of a shortcut added here, which has none to choose: the iPhone's for a new one. */
    private const val NEW_SHORTCUT_SIZE = "small"

    /** The feature's name on the wire, the iPhone's raw value: its own id but for the scores. */
    fun name(feature: AppFeature): String = if (feature == AppFeature.SCORE) "gpa" else feature.id

    private val featuresByName = AppFeature.entries.associateBy(::name)

    /**
     * The sections of a layout's [value]; null for one this build cannot show whole: a kind of
     * section it does not know, an entry of another shape, or two with one id, which Home's list
     * cannot hold. A shortcut to a feature it does not know is left out.
     */
    fun sections(value: JsonElement): List<HomeSection>? {
        if (!value.isJsonArray) return null
        val sections = value.asJsonArray.mapIndexed { index, element -> section(element, index) ?: return null }
        return sections.takeIf { all -> all.distinctBy { it.id }.size == all.size }
    }

    private fun section(element: JsonElement, index: Int): HomeSection? {
        val json = element.objectOrNull() ?: return null
        val id = json.get("id")?.stringOrNull() ?: return null
        val type = typesByName[json.get("type")?.stringOrNull()] ?: return null
        val visible = json.get("visible")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: return null
        val title = json.get("title")?.takeUnless { it.isJsonNull }?.let { it.stringOrNull() ?: return null }
        val shortcuts = json.get("shortcuts")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val read = shortcuts.map { shortcut(it) ?: return null }
        if (read.distinctBy { it.first }.size != read.size) return null
        val widgets = read.mapNotNull { (shortcut, feature) -> featuresByName[feature]?.let { WidgetItem(shortcut, it) } }
        // No title is the one its type has: each phone shows its own language's.
        val shown = title ?: if (type == HomeSectionType.CUSTOM) "" else type.defaultTitleKey
        return HomeSection(id, type, shown, sortOrder = index, isVisible = visible, widgets = widgets)
    }

    /** A shortcut's id and its feature's name; null for one of another shape. */
    private fun shortcut(element: JsonElement): Pair<String, String>? {
        val json = element.objectOrNull() ?: return null
        return (json.get("id")?.stringOrNull() ?: return null) to (json.get("feature")?.stringOrNull() ?: return null)
    }

    /** [sections] as a layout's value, over the one they were read from, [stored], if any. */
    fun layout(sections: List<HomeSection>, stored: JsonArray?): JsonArray {
        val before = stored?.associate { it.asJsonObject.get("id").asString to it.asJsonObject }.orEmpty()
        return JsonArray().apply { sections.forEach { add(json(it, before[it.id])) } }
    }

    private fun json(section: HomeSection, stored: JsonObject?): JsonObject = (stored?.deepCopy() ?: JsonObject()).apply {
        addProperty("id", section.id)
        addProperty("type", types.getValue(section.type))
        addProperty("visible", section.isVisible)
        // A custom section alone shows a title the student typed; of any other, one stored stays.
        if (section.type == HomeSectionType.CUSTOM && section.title.isNotEmpty()) addProperty("title", section.title)
        val before = stored?.getAsJsonArray("shortcuts")?.map { it.asJsonObject }.orEmpty()
        val byId = before.associateBy { it.get("id").asString }
        val shown = section.widgets.map { widget ->
            (byId[widget.id]?.deepCopy() ?: JsonObject().apply { addProperty("id", widget.id); addProperty("size", NEW_SHORTCUT_SIZE) })
                .apply { addProperty("feature", name(widget.feature)) }
        }
        add("shortcuts", array(withUnshown(shown, before, { it.get("id").asString }) { it.get("feature").asString !in featuresByName }))
    }

    /** The names in a tab list's [value]; null for anything but a list of strings. */
    fun tabNames(value: JsonElement): List<String>? {
        if (!value.isJsonArray) return null
        return value.asJsonArray.map { it.stringOrNull() ?: return null }
    }

    /** The bar [names] make here: the pages this build has, as many as the bar holds; the default for none. */
    fun tabs(names: List<String>): List<AppFeature> =
        names.filter(::isTab).mapNotNull(featuresByName::get).distinct()
            .take(AppFeature.MAX_CUSTOM_TABS).ifEmpty { AppFeature.defaultTabs }

    /**
     * [tabs] as a tab list's value, over the names they were read from, [stored], if any. Those past
     * the most the bar holds stay behind it while it is full; with room they would show on it unasked.
     */
    fun tabValue(tabs: List<AppFeature>, stored: JsonArray?): JsonArray {
        val before = stored?.let(::tabNames).orEmpty()
        val names = withUnshown(tabs.map(::name), before, { it }) { !isTab(it) }
        val past = if (tabs.size < AppFeature.MAX_CUSTOM_TABS) emptyList() else before.filter(::isTab).distinct().drop(AppFeature.MAX_CUSTOM_TABS)
        return array((names + past).distinct().map(::JsonPrimitive))
    }

    private fun isTab(name: String): Boolean = featuresByName[name]?.isImplemented == true

    /** [shown] with each of [before] that is [unshown] here put back after the one it followed, or last once that is gone. */
    private fun <T> withUnshown(shown: List<T>, before: List<T>, id: (T) -> String, unshown: (T) -> Boolean): List<T> {
        val all = shown.toMutableList()
        before.forEachIndexed { index, item ->
            if (!unshown(item)) return@forEachIndexed
            val followed = before.getOrNull(index - 1)?.let(id)
            val at = if (followed == null) 0 else all.indexOfFirst { id(it) == followed }.let { if (it < 0) all.size else it + 1 }
            all.add(at, item)
        }
        return all
    }

    private fun array(elements: List<JsonElement>) = JsonArray().apply { elements.forEach(::add) }

    private fun JsonElement.objectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject
}

/** This as a string; null for anything else, a number included. */
internal fun JsonElement.stringOrNull(): String? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

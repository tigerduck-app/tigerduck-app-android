package org.ntust.app.tigerduck.clubs

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.ntust.app.tigerduck.util.logSummary

/**
 * The names a club also goes by, per club id, from name-abbr's `club-search-keywords.json`, which
 * is edited by hand; its `name` is only for the reader (iOS ClubSearchKeywords).
 */
internal object ClubSearchKeywords {
    private const val TAG = "ClubSearchKeywords"
    private const val ASSET = "club-search-keywords.json"

    /** The table the app ships; none when it cannot be read, which leaves the clubs' own names to search. */
    fun bundled(context: Context): Map<Int, List<String>> = try {
        read(context.assets.open(ASSET).bufferedReader().use { it.readText() })
    } catch (e: Exception) {
        Log.w(TAG, "club keywords not read: ${e.logSummary()}")
        emptyMap()
    }

    fun read(json: String): Map<Int, List<String>> {
        val rows = JSONArray(json)
        return (0 until rows.length()).map(rows::getJSONObject).groupBy({ it.getInt("id") }) { row ->
            val keywords = row.getJSONArray("keywords")
            (0 until keywords.length()).map(keywords::getString)
        }.mapValues { it.value.flatten() }
    }
}

package org.ntust.app.tigerduck.evaluation

import android.content.SharedPreferences
import org.ntust.app.tigerduck.util.JvmContext

/**
 * SharedPreferences over [disk], a JVM test's own, that count their reads and keep an `apply()` in
 * memory only, as Android writes it to disk some time later: [disk] holds only what was committed,
 * what a process killed now would find at its next start. [landApplied] writes the rest.
 */
internal class RecordingPreferences(
    val disk: SharedPreferences = JvmContext().getSharedPreferences("disk", 0),
) : SharedPreferences by disk {
    var reads = 0
        private set

    /**
     * Whether a write to [disk] fails, as with storage full: a `commit()` then answers false, and
     * keeps its change in memory alone, as Android's own copy takes it before the file write fails.
     */
    var diskFull = false

    private val applied = mutableListOf<(SharedPreferences.Editor) -> Unit>()

    override fun getString(key: String?, defValue: String?): String? {
        reads++
        return pendingOr(key) { disk.getString(key, defValue) } as String?
    }

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
        reads++
        @Suppress("UNCHECKED_CAST")
        return (pendingOr(key) { disk.getStringSet(key, defValues) } as Set<String>?)?.toMutableSet()
    }

    override fun getLong(key: String?, defValue: Long): Long {
        reads++
        return pendingOr(key) { disk.getLong(key, defValue) } as Long
    }

    /** What an applied edit not yet on disk holds for [key], as Android serves it from memory; else [read]. */
    private fun pendingOr(key: String?, read: () -> Any?): Any? {
        val shown = JvmContext().getSharedPreferences("shown", 0)
        val edit = shown.edit()
        disk.all.forEach { (k, v) -> put(edit, k, v) }
        applied.forEach { it(edit) }
        edit.commit()
        return if (shown.contains(key)) shown.all[key] else read()
    }

    fun landApplied() {
        val edit = disk.edit()
        applied.forEach { it(edit) }
        applied.clear()
        edit.commit()
    }

    override fun edit(): SharedPreferences.Editor = Editor()

    private inner class Editor : SharedPreferences.Editor {
        private val changes = mutableListOf<(SharedPreferences.Editor) -> Unit>()

        private fun change(block: (SharedPreferences.Editor) -> Unit): SharedPreferences.Editor {
            changes += block
            return this
        }

        override fun putString(key: String?, value: String?) = change { it.putString(key, value) }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = change { it.putStringSet(key, values?.toMutableSet()) }
        override fun putInt(key: String?, value: Int) = change { it.putInt(key, value) }
        override fun putLong(key: String?, value: Long) = change { it.putLong(key, value) }
        override fun putFloat(key: String?, value: Float) = change { it.putFloat(key, value) }
        override fun putBoolean(key: String?, value: Boolean) = change { it.putBoolean(key, value) }
        override fun remove(key: String?) = change { it.remove(key) }
        override fun clear() = change { it.clear() }

        override fun commit(): Boolean {
            if (diskFull) {
                applied += changes
                return false
            }
            val edit = disk.edit()
            changes.forEach { it(edit) }
            return edit.commit()
        }

        override fun apply() {
            applied += changes
        }
    }

    private companion object {
        @Suppress("UNCHECKED_CAST")
        fun put(edit: SharedPreferences.Editor, key: String, value: Any?) {
            when (value) {
                is String -> edit.putString(key, value)
                is Set<*> -> edit.putStringSet(key, (value as Set<String>).toMutableSet())
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Float -> edit.putFloat(key, value)
            }
        }
    }
}

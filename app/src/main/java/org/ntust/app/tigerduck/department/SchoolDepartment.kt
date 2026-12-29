package org.ntust.app.tigerduck.department

/**
 * The signed-in student's own department, as the school names it: [name] is the Chinese one the
 * course catalog lists it under, null when the school has named none. Not [confirmed] once the
 * school was asked again and named none, which keeps the name it gave before. As iOS
 * `SchoolDepartment` (tigerduck-app#1318).
 */
data class SchoolDepartment(val name: String?, val checkedAtMs: Long, val confirmed: Boolean) {
    companion object {
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val CONFIRMED_MS = 30 * DAY_MS
        private const val UNCONFIRMED_MS = 7 * DAY_MS

        /** Whether the school is asked again: 30 days after it named a department, 7 after it named none, or never asked. */
        fun isDue(last: SchoolDepartment?, nowMs: Long): Boolean {
            last ?: return true
            return nowMs - last.checkedAtMs !in 0 until if (last.confirmed) CONFIRMED_MS else UNCONFIRMED_MS
        }
    }
}

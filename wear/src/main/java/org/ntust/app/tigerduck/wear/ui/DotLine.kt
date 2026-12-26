package org.ntust.app.tigerduck.wear.ui

/**
 * [parts] of a line about a class between dots, "TR-313 · Prof. Lin", leaving out each one that is
 * missing or blank, so a class with no room or no instructor has no dot left over.
 */
internal fun dotLine(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")

package org.ntust.app.tigerduck.data.moodle

/** Under the 255 bytes most file systems allow a name, with room for the partial file's. */
private const val MAX_NAME_BYTES = 200

/**
 * [name] as one file name: no slash, backslash or NUL, no leading dot to hide or climb
 * with, and at most [MAX_NAME_BYTES] bytes, its extension kept, where a file system allows
 * 255. A cut name whose extension could not be kept has no dot left, so it cannot end in
 * another extension that another app would open it by.
 */
internal fun safeFileName(name: String): String {
    val cleaned = name.replace(Regex("""[/\\\u0000]"""), "_").trim().trimStart('.').ifEmpty { "file" }
    if (cleaned.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES) return cleaned
    val dot = cleaned.lastIndexOf('.')
    val extension = if (dot > 0 && cleaned.length - dot <= 16) cleaned.substring(dot) else ""
    val budget = MAX_NAME_BYTES - extension.toByteArray(Charsets.UTF_8).size
    val stem = StringBuilder()
    var used = 0
    var i = 0
    val body = cleaned.substring(0, cleaned.length - extension.length)
    while (i < body.length) {
        val codePoint = body.codePointAt(i)
        val bytes = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
        if (used + bytes > budget) break
        stem.appendCodePoint(codePoint)
        used += bytes
        i += Character.charCount(codePoint)
    }
    val cut = stem.toString().ifEmpty { "file" }
    return if (extension.isEmpty()) cut.replace('.', '_') else cut + extension
}

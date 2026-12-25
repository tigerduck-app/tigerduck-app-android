package org.ntust.app.tigerduck.data.model

import com.google.gson.JsonElement
import org.ntust.app.tigerduck.shared.Course

// The file ImportedClassTableStore keeps. Reference fields are nullable and the rest primitive:
// Gson's Unsafe path skips Kotlin defaults, so a key missing from a file reads as null or zero.
// R8 keeps these through the existing `data.model.**` keep rule. Keys added since 4.1.x are null
// when absent and left out when null, so an older file reads, and is written back, as it was.

/** [version] guards a later layout: a file of another version is kept as it is, not read. */
data class ImportedClassTablesFileDto(
    val version: Int,
    /** The student ID signed in when the people were imported. */
    val owner: String?,
    val people: List<ImportedPersonDto?>?,
    /** The ETag of the pen pal list the pen pals were last read from; none before pen pals. */
    val penPalsETag: String?,
    /**
     * The versionCode of the build that read the pen pals from the backend; none without pen pals
     * or an ETag, and in a file from before the key, which counts as another build's.
     */
    val penPalsReadBy: Int?,
)

data class ImportedPersonDto(
    val id: String?,
    val studentId: String?,
    val nickname: String?,
    val importedAtMillis: Long,
    val sharedAtMillis: Long?,
    val terms: List<ImportedTermDto?>?,
    /**
     * Where the class table switcher lists the person (`ImportedPerson.Placement.stored`). A file
     * from before placements has none, which reads as the rotation; a file this version writes
     * stays readable by an older one, which ignores the key and drops it on its next save.
     */
    val placement: String?,
    /**
     * A pen pal's record, read from Gson's tree by `ImportedClassTableFile` rather than by
     * reflection, so that one value of a shape this build cannot read reads as absent, as iOS's
     * decode does. None, or JSON null, for an imported class table, as in every file before pen pals.
     */
    val penPal: JsonElement?,
)

data class ImportedTermDto(
    val semester: String?,
    val courseNos: List<String?>?,
    val courses: List<Course?>?,
    /** The courses withdrawn from; both null, and left out of the file, with none, as in one from before them. */
    val withdrawnNos: List<String?>? = null,
    val withdrawnCourses: List<Course?>? = null,
)

package org.ntust.app.tigerduck.ui.component

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every box to type in is a pill ([FieldShape]), one that grows past a line the large rounded
 * [MultilineFieldShape], and so are the What's New demos' mock fields.
 */
class FieldShapeTest {

    private fun corner(shape: androidx.compose.ui.graphics.Shape, height: Float): Float =
        (shape.createOutline(Size(300f, height), LayoutDirection.Ltr, Density(1f)) as Outline.Rounded).roundRect.topLeftCornerRadius.x

    @Test
    fun `a field is a pill, its ends as round as it is tall, and a tall one has Material's large corners`() {
        for (height in listOf(40f, 56f)) assertEquals(height / 2, corner(FieldShape, height), 0.01f)
        assertEquals(16f, corner(MultilineFieldShape, 240f), 0.01f)
    }

    /** One text field's call: where it is, which it is, and its arguments, its decoration among them. */
    private class Field(val where: String, val kind: String, val args: String, val before: String)

    /** Every call of a text field, or of a decoration box a custom field draws itself in, under [root]. */
    private fun fields(root: File): List<Field> = root.walk().filter { it.extension == "kt" }.flatMap { file ->
        val text = file.readText()
        FIELD.findAll(text).mapNotNull { match ->
            val lineStart = text.lastIndexOf('\n', match.range.first) + 1
            val head = text.substring(lineStart, match.range.first).trim()
            if (head.startsWith("//") || head.startsWith("*") || head.startsWith("import") || "fun " in head) return@mapNotNull null
            var depth = 1
            var end = match.range.last + 1
            while (depth > 0) {
                when (text[end]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                end++
            }
            val line = text.substring(0, match.range.first).count { it == '\n' } + 1
            val fnStart = text.lastIndexOf("fun ", match.range.first).coerceAtLeast(0)
            Field("${file.name}:$line", match.groupValues[1], text.substring(match.range.last + 1, end), text.substring(fnStart, match.range.first))
        }.toList()
    }.toList()

    @Test
    fun `every text field in the app is drawn in a shared field shape, a tall one in the large rounded one`() {
        val fields = fields(File("src/main/java/org/ntust/app/tigerduck"))
        // The ones this test was written against, so it cannot pass by finding none: the nickname of
        // an imported class table, the mail's body and recipients, a sign-in's account and password.
        val where = fields.map { it.where.substringBefore(':') }.toSet()
        for (known in listOf(
            "ClassTableImportHost.kt", "SchoolMailComposeScreen.kt", "MailRecipientTokenField.kt", "OutlinedAccountIdField.kt",
            "LoginSheet.kt", "SettingsSearchBar.kt", "LanguagePickerScreen.kt", "ServerFailureDebugScreen.kt",
        )) assertTrue("$known has no field this test sees", known in where)
        assertTrue("only ${fields.size} fields", fields.size >= 38)
        val excepted = mutableSetOf<Excepted>()
        for (field in fields) {
            // A BasicTextField drawn inside a container of its own takes the shape on that container.
            val shapes = if (field.kind == "BasicTextField" && !SHAPE.containsMatchIn(field.args)) field.before else field.args
            assertTrue("${field.where}: a ${field.kind} without FieldShape or MultilineFieldShape", SHAPE.containsMatchIn(shapes))
            val exception = EXCEPTIONS.firstOrNull { it.file == field.where.substringBefore(':') && it.marker in field.args }
            if (exception != null) excepted += exception
            val tall = exception != null || Regex("""\b(minLines|maxLines)\s*=""").containsMatchIn(field.args)
            if (tall) {
                assertTrue("${field.where}: grows past a line, or is excepted, so MultilineFieldShape", "MultilineFieldShape" in shapes)
            } else {
                assertTrue("${field.where}: one line, so a pill, FieldShape", Regex("""\bFieldShape\b""").containsMatchIn(shapes))
            }
        }
        assertEquals("every exception names a field", EXCEPTIONS.toSet(), excepted)
    }

    /** A one-line field that takes the rounded box on purpose: its [file], a [marker] in its arguments, and why. */
    private data class Excepted(val file: String, val marker: String, val why: String)

    @Test
    fun `the What's New demos draw their mock fields in the shape`() {
        val prompt = Regex("""R\.string\.\w*search_prompt|R\.string\.action_search\)""")
        val mocks = File("src/main/java/org/ntust/app/tigerduck/ui/screen/whatsnew").walk()
            .filter { it.extension == "kt" && prompt.containsMatchIn(it.readText()) }.toList()
        assertEquals(setOf("SettingsSearchPages.kt", "InformationSystemPages.kt", "ClubPages.kt"), mocks.map { it.name }.toSet())
        val shaped = Regex("""\bFieldShape\b|\bfieldOutline\(""")
        mocks.forEach { assertTrue("${it.name} draws a field without FieldShape", shaped.containsMatchIn(it.readText())) }
    }

    private companion object {
        val EXCEPTIONS = listOf(
            Excepted("MailRecipientTokenField.kt", "RecipientBubble", "its bubbles wrap onto more lines as recipients are added"),
            Excepted("SchoolMailComposeScreen.kt", "R.string.school_mail_subject", "consistency within the page: one box shape for the compose page"),
        )
        val FIELD = Regex("""\b(OutlinedTextField|TextField|BasicTextField|OutlinedSecureTextField|SecureTextField|DecorationBox)\s*\(""")
        val SHAPE = Regex("""\b(Multiline)?FieldShape\b""")
    }
}
